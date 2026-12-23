const test = require('node:test');
const assert = require('node:assert/strict');
const policy = require('../renderer/favorites-export-policy');

test('favorites export creates a valid M3U using one valid playback source per channel', () => {
  const url = 'https://streams.example/live.m3u8?token=a%2Fb&expires=123';
  const result = policy.buildFavoritesM3u({
    one: { name: 'News', tvgId: 'news.id', group: 'World', number: 7, logoUrl: 'https://img.example/news.png', sources: [{ url }, { url: 'https://backup.example/news' }] },
    broken: { name: 'No URL', sources: [{ url: 'javascript:alert(1)' }] },
  });
  assert.equal(result.count, 1);
  assert.equal(result.text, [
    '#EXTM3U',
    '#EXTINF:-1 tvg-id="news.id" tvg-name="News" group-title="World" tvg-logo="https://img.example/news.png" tvg-chno="7",News',
    url,
    '',
  ].join('\n'));
});

test('favorites export sanitizes metadata and rejects URL line injection without rewriting signed URLs', () => {
  const url = 'https://provider.example/channel?sig=abc%2F123&x=1';
  const result = policy.buildFavoritesM3u([{
    name: 'Sports\n#EXTINF:-1,Injected',
    tvgName: 'Sports "HD"',
    group: 'World, News\r\n#EXTVLCOPT:http-user-agent=bad',
    logoUrl: 'javascript:alert(1)',
    sources: [{ url: 'https://provider.example/one\n#EXTINF:-1,Injected' }, { url }],
  }]);
  assert.equal(result.count, 1);
  assert.ok(result.text.includes('Sports #EXTINF:-1,Injected'));
  assert.ok(result.text.includes('World, News #EXTVLCOPT:http-user-agent=bad'));
  assert.ok(!result.text.includes('javascript:'));
  assert.ok(!result.text.split('\n').some(line => line.startsWith('#EXTVLCOPT')));
  assert.ok(result.text.endsWith(`${url}\n`));
});

test('safe playback URLs are restricted to credential-free HTTP(S)', () => {
  assert.equal(policy.safeHttpUrl('https://provider.example/live?x=1'), 'https://provider.example/live?x=1');
  assert.equal(policy.safeHttpUrl('http://user:pass@provider.example/live'), '');
  assert.equal(policy.safeHttpUrl('file:///tmp/stream.m3u8'), '');
  assert.equal(policy.safeHttpUrl('https://provider.example/live\n#EXTINF'), '');
  assert.equal(policy.buildFavoritesM3u({ invalid: { sources: [{ url: 'file:///etc/passwd' }] } }).count, 0);
});
