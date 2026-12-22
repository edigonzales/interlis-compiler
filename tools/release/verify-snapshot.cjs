'use strict';

const assert = require('node:assert/strict');
const {createHash} = require('node:crypto');
const {execFileSync, spawn} = require('node:child_process');
const {once} = require('node:events');
const fs = require('node:fs');
const path = require('node:path');

const platforms = ['linux-x64', 'win32-x64'];
const curl = ['--fail', '--silent', '--show-error', '--location', '--max-time', '60'];

function publishedVersion(metadata, version, classifiers) {
    const remaining = new Set(classifiers);
    let published;
    let previousMac;
    for (const [, entry] of metadata.matchAll(/<snapshotVersion>([\s\S]*?)<\/snapshotVersion>/g)) {
        if (!/<extension>\s*zip\s*<\/extension>/.test(entry)) continue;
        const classifier = entry.match(/<classifier>([^<]*)<\/classifier>/)?.[1].trim() ?? '';
        const value = entry.match(/<value>\s*(\d+\.\d+\.\d+-\d{8}\.\d{6}-\d+)\s*<\/value>/)?.[1];
        assert(value?.startsWith(version.replace(/SNAPSHOT$/, '')), 'Wrong snapshot version for ' + classifier);
        // Maven can retain older classifiers after a platform leaves the build.
        if (classifier === 'darwin-arm64' && classifiers.includes('linux-x64') && !previousMac) {
            previousMac = value;
            continue;
        }
        assert(remaining.delete(classifier), 'Unexpected or duplicate ZIP classifier: ' + classifier);
        published ??= value;
        assert.equal(value, published, 'ZIPs belong to different snapshots');
    }
    assert.equal(remaining.size, 0, 'Missing published ZIP: ' + [...remaining].join(', '));
    if (previousMac) assert(Number(previousMac.split('-').at(-1)) < Number(published.split('-').at(-1)),
        'Unexpected macOS ZIP in the current snapshot');
    return published;
}

async function sha256(stream) {
    const hash = createHash('sha256');
    for await (const chunk of stream) hash.update(chunk);
    return hash.digest('hex');
}

async function downloadChecksum(url) {
    const child = spawn('curl', [...curl, url.href], {stdio: ['ignore', 'pipe', 'inherit']});
    const [[code], checksum] = await Promise.all([once(child, 'close'), sha256(child.stdout)]);
    assert.equal(code, 0, 'Failed to download ' + url.href);
    return checksum;
}

async function verify(repository, artifactId, bundle) {
    const cli = artifactId === 'interlis-compiler-cli';
    const gui = artifactId === 'interlis-compiler-gui';
    const bindist = ['interlis-compiler-bindist', 'interlis-compiler-gui-bindist', 'interlis-validator-bindist'].includes(artifactId);
    assert(repository && (cli || gui || bindist || artifactId === 'interlis-lsp-distribution') && bundle && process.argv.length === 5,
        'Supply the Maven repository URL, artifact ID, and verified snapshot ZIP directory');
    const classifiers = cli || gui ? platforms : [''];
    const archives = [];
    let version;
    for (const classifier of classifiers) {
        const directory = path.join(bundle, classifier);
        const suffix = classifier ? '-' + classifier : '';
        const prefix = cli ? 'interlis-compiler' : artifactId;
        const files = fs.readdirSync(directory);
        const pattern = new RegExp('^' + prefix + '-(\\d+\\.\\d+\\.\\d+-SNAPSHOT)' + suffix + '\\.zip$');
        const zips = files.filter(name => pattern.test(name));
        assert.equal(zips.length, 1, 'Expected one verified ZIP in ' + directory);
        const zip = zips[0];
        const localVersion = zip.match(pattern)[1];
        version ??= localVersion;
        assert.equal(localVersion, version, 'Different local ZIP versions');
        const checksum = await sha256(fs.createReadStream(path.join(directory, zip)));
        if (bindist || cli || gui) {
            assert.equal(fs.readFileSync(path.join(directory, 'SHA256SUMS'), 'utf8').trim(), checksum + '  ' + zip,
                'Local ZIP checksum mismatch: ' + zip);
        }
        if (!cli) assert.equal(files.length, bindist || gui ? 2 : 1, 'Expected only the verified snapshot files');
        archives.push({suffix, checksum});
    }

    const base = new URL('guru/interlis/' + artifactId + '/' + version + '/', repository);
    const metadata = execFileSync('curl', [...curl, new URL('maven-metadata.xml', base).href], {encoding: 'utf8'});
    const published = publishedVersion(metadata, version, classifiers);
    let summary = '### ' + artifactId + ' snapshot for `' + process.env.GITHUB_SHA + '`\n\n';
    for (const {suffix, checksum} of archives) {
        const name = artifactId + '-' + published + suffix + '.zip';
        const url = new URL(name, base);
        assert.equal(await downloadChecksum(url), checksum, 'Published ZIP checksum mismatch: ' + name);
        console.log('Verified snapshot: ' + url.href);
        summary += '[' + name + '](' + url.href + ')\n\nSHA-256 `' + checksum + '`\n\n';
    }
    if (process.env.GITHUB_STEP_SUMMARY) fs.appendFileSync(process.env.GITHUB_STEP_SUMMARY, summary);
}

if (require.main === module) {
    verify(...process.argv.slice(2)).catch(error => {
        console.error(error);
        process.exitCode = 1;
    });
}
module.exports = {publishedVersion};
