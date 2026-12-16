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
const platforms = ['linux-x64', 'win32-x64', 'darwin-arm64'];

function zip(classifier, value = published) {
    return '<snapshotVersion>' + (classifier ? '<classifier>' + classifier + '</classifier>' : '')
        + '<extension>zip</extension><value>' + value + '</value></snapshotVersion>';
}

const metadata = platforms.map(target => zip(target)).join('');

test('CLI ZIPs share one timestamp and build number regardless of metadata order', () => {
    const pom = '<snapshotVersion><extension>pom</extension><value>' + published + '</value></snapshotVersion>';
    assert.equal(publishedVersion(pom + metadata, version, [...platforms].reverse()), published);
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

test('CLI downloads match the verified platform bytes before reporting links', t => {
    const root = fs.mkdtempSync(path.join(os.tmpdir(), 'compiler-cli-'));
    t.after(() => fs.rmSync(root, {recursive: true, force: true}));
    const artifact = 'interlis-compiler-cli';
    const repository = path.join(root, 'guru', 'interlis', artifact, version);
    const summary = path.join(root, 'summary.md');
    fs.mkdirSync(repository, {recursive: true});
    fs.writeFileSync(path.join(repository, 'maven-metadata.xml'), '<metadata>' + metadata + '</metadata>');
    for (const target of platforms) {
        const directory = path.join(root, target);
        const zip = `interlis-compiler-${version}-${target}.zip`;
        const checksum = createHash('sha256').update(target).digest('hex');
        fs.mkdirSync(directory);
        fs.writeFileSync(path.join(directory, zip), target);
        fs.writeFileSync(path.join(directory, 'SHA256SUMS'), checksum + '  ' + zip + '\n');
        fs.writeFileSync(path.join(repository, `${artifact}-${published}-${target}.zip`), target);
    }
    const verify = () => spawnSync(process.execPath, [
        require.resolve('./verify-snapshot.cjs'), pathToFileURL(root + path.sep).href, artifact, root,
    ], {encoding: 'utf8', env: {...process.env, GITHUB_STEP_SUMMARY: summary}});
    const result = verify();
    assert.equal(result.status, 0, result.stderr);
    const links = fs.readFileSync(summary, 'utf8');
    for (const target of platforms) assert(links.includes(`${artifact}-${published}-${target}.zip`));

    fs.unlinkSync(summary);
    fs.writeFileSync(path.join(repository, `${artifact}-${published}-darwin-arm64.zip`), 'changed');
    const changed = verify();
    assert.equal(changed.status, 1);
    assert.match(changed.stderr, /Published ZIP checksum mismatch/);
    assert(!fs.existsSync(summary));
});
