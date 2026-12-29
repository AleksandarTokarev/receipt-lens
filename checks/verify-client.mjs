// Offline regression check for the three reviewed, Prettier-formatted 3.1.0 bundles.
// Pin the input files before evaluating only the listed methods. No imports from the APK.
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';

function reviewed(file, hash) {
  const bytes = readFileSync(new URL('../analysis/js/' + file, import.meta.url));
  assert.equal(createHash('sha256').update(bytes).digest('hex'), hash,
    'Source changed. Review the methods and their line ranges again before running.');
  const lines = bytes.toString('utf8').split(/\r?\n/);
  return (first, last) => lines.slice(first - 1, last).join('\n');
}
const main = reviewed('Main-BUVYoNrz.js', '49f0b878aa0ba257e32872edd69934e70132ae0c8ea964a718a3a7e7739ad1e1');
const http = reviewed('axios-smqAn49g.js', 'cca3b5691c9a427f4d163c7f5182758ba5fe9cd46c3a1693a3204e15781f4efe');
const utils = reviewed('utils-CnTowiAF.js', 'd8cd7a112a3e47077c6f8de32c2f415fe66d331081be2f541919fcea64f22e50');
const methods = (source, bindings) => runInNewContext('({' + source + '})', bindings,
    {timeout: 1000, contextCodeGeneration: {strings: false, wasm: false}});

const fixture = [0, 1, 127, -128, -1, 29];
const expected = Buffer.from(fixture).toString('base64');
let scanned;
const screen = {
  $q: {platform: {is: {android: true}}, loading: {show() {}, hide() {}}},
  showScanningOverlay() {}, hideScanningOverlay() {},
  handleScanErrorMsg(error) {throw error;},
  $t: key => key,
  $Utils: {setStorage() {}},
  sendBarcode(data) {scanned = data;}
};
const scan = methods(main(447, 468), {
  btoa, Ee: async () => ({barcode: {bytes: fixture}})
});
await scan.mlkit.call(screen);
assert.equal(scanned, expected);

// Exercise the Basic scanner's conversion after the audio step.
const basic = methods('convert(t) {' + main(598, 608) + '}', {btoa});
basic.convert.call(screen, {content: String.fromCharCode(0, 1, 127, 128, 255, 29), format: 'DATA_MATRIX'});
assert.equal(scanned, expected);
basic.convert.call(screen, {content: '\u0100', format: 'DATA_MATRIX'});
assert.equal(scanned, 'AA=='); // the high byte is lost
console.log('Both encoders matched for 8-bit input. Basic mapped U+0100 to 0x00.');

let request;
let status = 200;
let locale = 'mk';
// The base URL definition is intentionally excluded. This stub never opens a connection.
const client = methods(http(2221, 2268) + '\n' + http(2344, 2358), {
  vn: '', Gn: true, b: {POST: 'post'}, ee: {OK: 200},
  yt: {async request(options) {
    request = JSON.parse(JSON.stringify(options));
    return {status, data: {}};
  }}
});
screen.$Utils.getCurrentLanguageForApi = methods(utils(6917, 6932), {
  window: {localStorage: {getItem: () => locale}}
}).getCurrentLanguageForApi;
for (const [name, language] of [['mk', 1], ['en', 0], ['al', 2]]) {
  locale = name;
  const result = await client.sendBarcode(screen, expected, 0);
  assert.equal(result.isValid, true);
  assert.deepEqual(request, {
    method: 'POST', url: '/api/barcode',
    headers: {'Content-Type': 'application/json'},
    connectTimeout: 10000, readTimeout: 10000,
    data: {barcode: expected, language}
  });
  console.log(name, JSON.stringify(request.data));
}
for (status of [201, 401, 422, 500]) {
  assert.equal((await client.sendBarcode(screen, expected, 0)).isValid, false);
}
console.log('Offline checks passed. No real session, receipt, or network transport.');
