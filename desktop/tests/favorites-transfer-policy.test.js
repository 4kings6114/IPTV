const test = require('node:test');
const assert = require('node:assert/strict');
const policy = require('../renderer/favorites-transfer-policy');

test('shared favorites export produces the cross-platform schema with newest favorites first', () => {
  const result = policy.buildTransferJson({
    older: { key: 'id:older.ir', savedAt: 100 },
    newer: { key: 'id:bbcpersian.uk', savedAt: 200 },
  }, '2026-12-24T12:00:00.000Z');
  assert.equal(result.count, 2);
  const parsed = JSON.parse(result.text);
  assert.equal(parsed.format, '4kings-tv-favorites');
  assert.equal(parsed.schema, 1);
  assert.equal(parsed.app, '4Kings TV');
  assert.equal(parsed.platform, 'windows');
  assert.equal(parsed.exported_at, '2026-12-24T12:00:00.000Z');
  assert.deepEqual(parsed.favorites, ['id:bbcpersian.uk', 'id:older.ir']);
});

test('shared favorites export deduplicates, cleans and caps keys', () => {
  const favorites = {
    a: { key: ' id:a.ir ', savedAt: 3 },
    dup: { key: 'id:a.ir', savedAt: 2 },
    bad: { key: 'bad\nkey', savedAt: 1 },
    empty: { key: '', savedAt: 1 },
  };
  const result = policy.buildTransferJson(favorites, 'now');
  const parsed = JSON.parse(result.text);
  assert.deepEqual(parsed.favorites, ['id:a.ir']);

  const many = {};
  for (let i = 0; i < 6000; i += 1) many[`k${i}`] = { key: `id:chan${i}.ir`, savedAt: i };
  const big = policy.buildTransferJson(many, 'now');
  assert.equal(big.count, 5000);
});

test('shared favorites import parses the Android-side format and tolerates object entries', () => {
  const raw = JSON.stringify({
    format: '4kings-tv-favorites',
    schema: 1,
    app: '4Kings TV',
    platform: 'android',
    exported_at_ms: 1735000000000,
    favorites: ['id:bbcpersian.uk', 'name:ir:pressa', { key: 'id:irib1.ir' }, 'id:bbcpersian.uk', '', 'x'.repeat(300)],
  });
  const result = policy.parseTransferJson(raw);
  assert.deepEqual(result.keys, ['id:bbcpersian.uk', 'name:ir:pressa', 'id:irib1.ir']);
  assert.equal(result.count, 3);
});

test('shared favorites import rejects other JSON, wrong formats and future versions', () => {
  assert.throws(() => policy.parseTransferJson('not json'), /Invalid shared favorites JSON/);
  assert.throws(() => policy.parseTransferJson('[]'), /not a shared 4Kings TV favorites file/);
  assert.throws(() => policy.parseTransferJson('{"app":"4KingsTV-Desktop","schema":1}'), /not a shared 4Kings TV favorites file/);
  assert.throws(() => policy.parseTransferJson('{"format":"4kings-tv-favorites","schema":2,"favorites":[]}'), /Unsupported shared favorites version/);
  assert.throws(() => policy.parseTransferJson('{"format":"4kings-tv-favorites","schema":1}'), /Invalid shared favorites JSON/);
});

test('shared favorites round-trips between the two builders byte-semantically', () => {
  const exported = policy.buildTransferJson([
    { key: 'id:one.ir', savedAt: 1 },
    { key: 'name:us:cnn', savedAt: 2 },
  ], '2026-12-24T00:00:00.000Z');
  const imported = policy.parseTransferJson(exported.text);
  assert.deepEqual(imported.keys, ['name:us:cnn', 'id:one.ir']);
});
