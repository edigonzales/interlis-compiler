// Deterministic probes of the installed CLI; uses an isolated home and local HTTP server.
const fs = require('node:fs'), path = require('node:path'), http = require('node:http');
const cp = require('node:child_process'), crypto = require('node:crypto'), assert = require('node:assert/strict');
const root = path.resolve(__dirname, '../..');
const out = path.join(root, 'build/verification/repository-cache');
fs.mkdirSync(out, {recursive: true});
const launcher = path.resolve(process.argv[2] || path.join(root, 'interlis-compiler-cli/build/install/interlis-compiler/bin',
    process.platform === 'win32' ? 'interlis-compiler.bat' : 'interlis-compiler'));
const dir = fs.mkdtempSync(path.join(out, 'run-')), home = path.join(dir, 'home');
fs.mkdirSync(home);
const input = path.join(dir, 'Projekt.ili');
const project = 'INTERLIS 2.4; MODEL Projekt AT "x" VERSION "1" = IMPORTS Basis; END Projekt.';
fs.writeFileSync(input, project);
let model = 'INTERLIS 2.4; MODEL Basis AT "x" VERSION "1" = END Basis.';
let index = '<TRANSFER><ModelMetadata><Name>Basis</Name><SchemaLanguage>ili2_4</SchemaLanguage><Version>1</Version><File>Basis.ili</File><md5>' + crypto.createHash('md5').update(model).digest('hex') + '</md5></ModelMetadata></TRANSFER>';
let mode = 'identity';
const requests = [], cases = [];
const server = http.createServer((req, res) => {
    const body = ['/ilimodels.xml', '/custom-index.xml'].includes(req.url) ? index : req.url === '/Basis.ili' ? model : null;
    const tag = '"' + crypto.createHash('sha256').update(body || '').digest('hex') + '"';
    const status = body === null ? 404 : 200;
    requests.push({url: req.url, status, encoding: req.headers['accept-encoding'], condition: req.headers['if-none-match'] || null, modified: req.headers['if-modified-since'] || null});
    res.setHeader('Vary', 'Accept-Encoding');
    if (mode === 'no-store') res.setHeader('Cache-Control', 'no-store');
    if (mode === 'gzip') res.setHeader('Content-Encoding', 'gzip');
    if (body !== null) res.setHeader('ETag', tag);
    res.writeHead(status).end(status === 200 ? body : undefined);
});
async function run(name, args, exit = 0) {
    const start = requests.length;
    const result = await new Promise((resolve, reject) => {
        const child = cp.spawn(launcher, args, {cwd: dir, env: {...process.env, JAVA_OPTS: '-Duser.home=' + home}, stdio: ['ignore', 'pipe', 'pipe']});
        let stdout = '', stderr = '';
        const timer = setTimeout(() => child.kill('SIGKILL'), 20000);
        child.stdout.on('data', x => stdout += x); child.stderr.on('data', x => stderr += x);
        child.on('error', reject);
        child.on('close', (exitCode, signal) => { clearTimeout(timer); resolve({exitCode, signal, stdout, stderr}); });
    });
    const row = {name, command: [launcher, ...args], ...result, http: requests.slice(start)};
    cases.push(row);
    fs.writeFileSync(path.join(out, 'results.json'), JSON.stringify({passed: false, cases}, null, 2));
    assert.equal(result.signal, null, name); assert.equal(result.exitCode, exit, name + ': ' + result.stderr);
    assert.ok(row.http.every(r => r.encoding === 'identity' && r.condition === null && r.modified === null), JSON.stringify(row.http));
    return row;
}
function modelCacheFile() {
    return path.join(home, '.interlis-cache', crypto.createHash('sha256').update(model).digest('hex'));
}
function ordered(row, base, downloads = [], savedLock) {
    const lines = row.stderr.trimEnd().split(/\r?\n/);
    assert.match(lines[0], /^Info: interlis-compiler /);
    assert.match(lines.at(-1), /^Info: \.\.\.compiler run done /);
    const progress = lines.slice(1, -1);
    assert.deepEqual(progress, [
        '',
        'Info: lookup    <Basis> in <' + base + '>',
        ...downloads.filter(file => file === 'ilimodels.xml').map(file => 'Info: download  <' + base + file + '>'),
        'Info: selected  <Basis> (1) from <' + base + 'Basis.ili>',
        downloads.includes('Basis.ili') ? 'Info: download  <' + base + 'Basis.ili>'
            : 'Info: cache hit <' + modelCacheFile() + '>',
        ...(savedLock ? ['Info: save lock <' + savedLock + '>'] : []),
        ''
    ], row.stderr);
    assert.doesNotMatch(row.stderr, /Loaded from|Cache could not be used| \[ILI-/);
}
(async () => {
    await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
    const base = 'http://127.0.0.1:' + server.address().port + '/';
    const common = [input, '--repository', base, '--no-proxy'];
    const lock = path.join(dir, 'project.lock');
    const cold = await run('cold', ['check', ...common, '--verbose', '--write-lock', lock]);
    ordered(cold, base, ["ilimodels.xml", "Basis.ili"], lock); assert.deepEqual(cold.http.map(r => r.status), [200, 200]); assert.equal(cold.stdout, '');
    for (const command of ['check', 'compile', 'analyze', 'diagram']) {
        const hot = await run('warm-' + command, [command, ...common, '--verbose', '--warnings', 'reject', ...(command === 'diagram' ? ['--format', 'json'] : [])]);
        ordered(hot, base); assert.deepEqual(hot.http.map(r => r.status), []);
        if (command === 'diagram') assert.ok(JSON.parse(hot.stdout)); else assert.equal(hot.stdout, '');
    }
    const de = await run('german', ['compile', ...common, '--verbose', '--diagnostic-language', 'de']);
    assert.ok(de.stderr.includes('Info: suche     <Basis> in <' + base + '>'));
    assert.ok(de.stderr.includes('Info: gewählt   <Basis> (1) aus <' + base + 'Basis.ili>'));
    assert.doesNotMatch(de.stderr, /Gültigkeitsfrist| \[ILI-/);
    const compact = await run('compact', ['check', ...common]); assert.equal(compact.stderr, ''); assert.equal(compact.stdout, '');
    const json = await run('json', ['check', ...common, '--json']);
    const jsonVerbose = await run('json-verbose', ['check', ...common, '--json', '--verbose']);
    assert.deepEqual(JSON.parse(json.stdout), JSON.parse(jsonVerbose.stdout)); assert.equal(jsonVerbose.stderr, '');
    for (const locked of [false, true]) {
        const row = await run('offline-' + locked, ['compile', ...common, '--offline', '--verbose', ...(locked ? ['--read-lock', lock] : [])]);
        assert.equal(row.http.length, 0);
        if (locked) {
            assert.doesNotMatch(row.stderr, /^Info: (?:lookup|selected|download|Loaded from) /m);
            assert.deepEqual(row.stderr.trimEnd().split(/\r?\n/).slice(1, -1), [
                '', 'Info: read lock <' + lock + '>', 'Info: cache hit <' + modelCacheFile() + '>',
                '      source:   <' + base + 'Basis.ili>', ''
            ]);
        } else ordered(row, base);
    }
    assert.equal(fs.readFileSync(modelCacheFile(), 'utf8'), model);
    fs.writeFileSync(modelCacheFile(), 'damaged model bytes');
    const damaged = await run('offline-corrupt-model', ['compile', ...common, '--offline', '--read-lock', lock, '--verbose'], 1);
    assert.equal(damaged.http.length, 0);
    assert.doesNotMatch(damaged.stderr, /Info: cache hit /);
    assert.match(damaged.stderr, /verified content is unavailable offline/);
    fs.writeFileSync(modelCacheFile(), model);

    const explicitIndex = [input, '--repository', base + 'custom-index.xml', '--no-proxy', '--verbose'];
    const explicitCold = await run('explicit-index-first', ['check', ...explicitIndex]);
    assert.deepEqual(explicitCold.http.map(r => r.url), ['/custom-index.xml']);
    const explicitWarm = await run('explicit-index-warm', ['check', ...explicitIndex]);
    ordered(explicitWarm, base);
    assert.equal(explicitWarm.http.length, 0);
    assert.doesNotMatch(explicitWarm.stderr, /custom-index\.xml/);
    const local = path.join(dir, 'Local.ili'); fs.writeFileSync(local, 'INTERLIS 2.4; MODEL Local AT "x" VERSION "1" = END Local.');
    const noWork = await run('no-work', ['check', local, '--repository', base, '--verbose']);
    assert.equal(noWork.http.length, 0);
    assert.match(noWork.stderr, /^Info: interlis-compiler [^\r\n]+\r?\nInfo: \.\.\.compiler run done \d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\r?\n$/);
    const missing = await run('missing', ['check', '--root', 'Absent', '--repository', base, '--offline', '--verbose'], 1);
    const lookup = missing.stderr.indexOf('Info: lookup    <Absent>');
    assert.ok(lookup >= 0 && lookup < missing.stderr.indexOf('Error: ')); assert.equal(missing.http.length, 0);
    assert.match(missing.stderr.trimEnd().split('\n').at(-1), /^Error: \.\.\.compiler run failed \d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/);
    fs.writeFileSync(input, project.replace('END Projekt.', 'TOPIC T = CLASS C = value : Missing; END C; END T; END Projekt.'));
    const bad = await run('compiler-error', ['compile', ...common, '--verbose', '--diagnostic-language', 'de'], 1);
    const badLookup = bad.stderr.indexOf('Info: suche     <Basis>');
    assert.ok(badLookup >= 0 && badLookup < bad.stderr.indexOf('Error: '));
    assert.match(bad.stderr, /^Error: .*Projekt\.ili:\d+:\d+: .*'Missing'.*nicht aufgelöst/m);
    assert.doesNotMatch(bad.stderr, / \[ILI-/);
    const badJson = await run('compiler-error-json', ['compile', ...common, '--json'], 1);
    assert.ok(JSON.parse(badJson.stdout).diagnostics.some(d => d.code === 'ILI-SEM-0001' && d.range.source.endsWith('/Projekt.ili')));
    assert.equal(bad.stdout, ''); fs.writeFileSync(input, project);
    const disabled = await run('no-cache', ['check', ...common, '--no-cache', '--verbose']);
    ordered(disabled, base, ["ilimodels.xml", "Basis.ili"]); assert.deepEqual(disabled.http.map(r => r.status), [200, 200]);
    mode = 'no-store';
    const privateRun = await run('no-store', ['check', ...common, '--cache', path.join(dir, 'private-cache'), '--verbose']);
    ordered(privateRun, base, ["ilimodels.xml", "Basis.ili"]); assert.deepEqual(privateRun.http.map(r => r.status), [200, 200]);
    mode = 'gzip';
    const compressed = await run('unexpected-compression', ['check', ...common, '--cache', path.join(dir, 'gzip-cache'), '--verbose'], 1);
    assert.match(compressed.stderr, /^Error: .*input\/output failure while loading/m);
    assert.ok(!fs.existsSync(path.join(dir, 'gzip-cache', 'by-url'))); assert.ok(!compressed.stderr.includes('Info: download  '));
    mode = 'identity';
    const color = await run('color-always', ['check', ...common, '--verbose', '--color', 'always']);
    assert.ok(color.stderr.startsWith('\x1b[36mInfo:\x1b[0m')); assert.ok(color.stderr.includes('\x1b[36mInfo:\x1b[0m selected  <Basis>'));
    const plain = await run('color-never', ['check', ...common, '--verbose', '--color', 'never']);
    assert.ok(!plain.stderr.includes('\x1b')); ordered(plain, base);
    assert.deepEqual(color.stderr.replace(/\x1b\[\d+m/g, '').split(/\r?\n/).slice(0, -2),
        plain.stderr.split(/\r?\n/).slice(0, -2));
    // Expire only the index: same model MD5 avoids a model download.
    const indexEntry = path.join(home, '.interlis-cache', 'by-url', 'http',
        '127.0.0.1~p' + server.address().port, 'ilimodels.xml', '.current.xml');
    const expireIndex = () => fs.writeFileSync(indexEntry, fs.readFileSync(indexEntry, 'utf8').replace(/downloaded-at="[^"]+"/, 'downloaded-at="2000-01-01T00:00:00Z"'));
    expireIndex();
    const expired = await run('expired-index', ['check', ...common, '--verbose']);
    ordered(expired, base, ["ilimodels.xml"]); assert.deepEqual(expired.http.map(r => r.url), ['/ilimodels.xml']);
    // New index MD5 requires an immediate model refresh despite its seven-day TTL.
    model += '\n!! changed model bytes';
    index = index.replace(/<md5>[^<]+<\/md5>/, '<md5>' + crypto.createHash('md5').update(model).digest('hex') + '</md5>');
    expireIndex();
    const changed = await run('changed-model-md5', ['check', ...common, '--verbose']);
    ordered(changed, base, ["ilimodels.xml", "Basis.ili"]); assert.deepEqual(changed.http.map(r => r.url), ['/ilimodels.xml', '/Basis.ili']);
    const version = await run('version', ['version', '--json']);
    assert.equal(JSON.parse(version.stdout).diagnosticCatalogVersion, 'interlis-diagnostics/v4');
    const lib = path.resolve(path.dirname(launcher), '../lib');
    const jars = Object.fromEntries(fs.readdirSync(lib).filter(f => f.endsWith('.jar')).sort()
        .map(f => [f, crypto.createHash('sha256').update(fs.readFileSync(path.join(lib, f))).digest('hex')]));
    fs.writeFileSync(path.join(out, 'results.json'), JSON.stringify({passed: true, node: process.version, javaHome: process.env.JAVA_HOME, launcher, cases, jars}, null, 2));
    console.log('ILI2C_CACHE_POLICY_PROCESSES_PASS ' + cases.length);
})().catch(error => {
    fs.writeFileSync(path.join(out, 'failed.json'), JSON.stringify({error: String(error), cases}, null, 2));
    console.error(error); process.exitCode = 1;
}).finally(() => { server.closeAllConnections(); server.close(); });
