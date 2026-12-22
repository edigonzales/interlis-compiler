'use strict';

const assert = require('node:assert/strict');
const {spawnSync} = require('node:child_process');
const {createHash} = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const test = require('node:test');
const {pathToFileURL} = require('node:url');
const {publishedVersion} = require('./verify-snapshot.cjs');

const version = '0.2.0-SNAPSHOT';
const published = '0.2.0-20261216.072803-33';
const platforms = ['linux-x64', 'win32-x64'];

function zip(classifier, value = published) {
    return '<snapshotVersion>' + (classifier ? '<classifier>' + classifier + '</classifier>' : '')
        + '<extension>zip</extension><value>' + value + '</value></snapshotVersion>';
}

const metadata = platforms.map(target => zip(target)).join('');

test('CLI ZIPs share one timestamp and build number regardless of metadata order', () => {
    const pom = '<snapshotVersion><extension>pom</extension><value>' + published + '</value></snapshotVersion>';
    assert.equal(publishedVersion(pom + metadata, version, [...platforms].reverse()), published);
});

test('only a previous macOS build may remain in platform metadata', () => {
    const old = zip('darwin-arm64', '0.2.0-20261215.072803-32');
    assert.equal(publishedVersion(old + metadata, version, platforms), published);
    assert.throws(() => publishedVersion(metadata + zip('darwin-arm64'), version, platforms), /Unexpected macOS/);
    assert.throws(() => publishedVersion(old + zip('linux-x64'), version, platforms), /Missing published ZIP/);
});

test('missing or duplicate platforms fail verification', () => {
    assert.throws(() => publishedVersion(zip('linux-x64'), version, platforms), /Missing published ZIP/);
    assert.throws(() => publishedVersion(metadata + zip('linux-x64'), version, platforms), /duplicate ZIP/);
});

test('mixed builds and unrelated versions fail verification', () => {
    const mixed = metadata.replace(published, '0.2.0-20261216.072803-32');
    assert.throws(() => publishedVersion(mixed, version, platforms), /different snapshots/);
    assert.throws(() => publishedVersion(metadata, '0.3.0-SNAPSHOT', platforms), /Wrong snapshot version/);
});

test('bindist and LSP require a single unclassified ZIP', () => {
    assert.equal(publishedVersion(zip(), version, ['']), published);
    assert.throws(() => publishedVersion(zip('linux-x64'), version, ['']), /Unexpected/);
    assert.throws(() => publishedVersion(zip() + zip(), version, ['']), /duplicate ZIP/);
});

for (const artifact of ['interlis-compiler-cli', 'interlis-compiler-gui', 'interlis-compiler-gui-bindist', 'interlis-validator-bindist']) {
    test(artifact + ' verifies local and downloaded bytes before reporting links', t => {
        const root = fs.mkdtempSync(path.join(os.tmpdir(), 'compiler-snapshot-'));
        t.after(() => fs.rmSync(root, {recursive: true, force: true}));
        const repository = path.join(root, 'guru', 'interlis', artifact, version);
        const bundle = path.join(root, 'input');
        const summary = path.join(root, 'summary.md');
        const targets = artifact.endsWith('-bindist') ? [''] : platforms;
        fs.mkdirSync(repository, {recursive: true});
        fs.writeFileSync(path.join(repository, 'maven-metadata.xml'),
            '<metadata>' + targets.map(target => zip(target)).join('') + '</metadata>');
        const downloads = [];
        for (const target of targets) {
            const directory = path.join(bundle, target);
            const suffix = target ? '-' + target : '';
            const prefix = artifact === 'interlis-compiler-cli' ? 'interlis-compiler' : artifact;
            const archive = `${prefix}-${version}${suffix}.zip`;
            const bytes = artifact + suffix;
            const checksum = createHash('sha256').update(bytes).digest('hex');
            fs.mkdirSync(directory, {recursive: true});
            fs.writeFileSync(path.join(directory, archive), bytes);
            fs.writeFileSync(path.join(directory, 'SHA256SUMS'), checksum + '  ' + archive + '\n');
            const download = `${artifact}-${published}${suffix}.zip`;
            fs.writeFileSync(path.join(repository, download), bytes);
            downloads.push(download);
        }
        const verify = () => spawnSync(process.execPath, [
            require.resolve('./verify-snapshot.cjs'), pathToFileURL(root + path.sep).href, artifact, bundle,
        ], {encoding: 'utf8', env: {...process.env, GITHUB_STEP_SUMMARY: summary}});
        const result = verify();
        assert.equal(result.status, 0, result.stderr);
        const links = fs.readFileSync(summary, 'utf8');
        for (const download of downloads) assert(links.includes(download));

        fs.unlinkSync(summary);
        fs.writeFileSync(path.join(repository, downloads.at(-1)), 'changed');
        const changed = verify();
        assert.equal(changed.status, 1);
        assert.match(changed.stderr, /Published ZIP checksum mismatch/);
        assert(!fs.existsSync(summary));

        fs.writeFileSync(path.join(bundle, targets[0], 'SHA256SUMS'), 'invalid');
        const mismatch = verify();
        assert.equal(mismatch.status, 1);
        assert.match(mismatch.stderr, /Local ZIP checksum mismatch/);
        assert(!fs.existsSync(summary));
    });
}
