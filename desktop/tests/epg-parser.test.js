const test = require('node:test');
const assert = require('node:assert/strict');
const { parse, addChannels } = require('../renderer/epg-parser');

const guide = body => `<?xml version="1.0"?>\n<!DOCTYPE tv SYSTEM "xmltv.dtd">\n<tv generator-info-name="x">${body}</tv>\n`;
const show = (channel, start, title, extra = '') => `<programme start="${start} +0000" stop="20261231230000 +0000" channel="${channel}"><title lang="fa">${title}</title>${extra}</programme>`;

test('programmes are indexed by channel id, simplified id and display name, in time order', () => {
  const { channels, count } = parse(guide(`
    <channel id="News.ir@SD"><display-name lang="fa">شبکه خبر</display-name><display-name>News &amp; More</display-name><icon src="a.png"/></channel>
    ${show('News.ir@SD', '20261223130000', 'Second')}${show('News.ir@SD', '20261223120000', 'First', '<desc>A &lt;b&gt; &#1587;</desc>')}`), 10);
  assert.equal(count, 2);
  assert.deepEqual(channels[0].keys, ['newsirsd', 'news', 'شبکهخبر', 'newsmore']);
  assert.deepEqual(channels[0].items.map(item => item.t), ['First', 'Second']);
  assert.equal(channels[0].items[0].d, 'A <b> س');
  assert.equal(channels[0].items[0].s, Date.UTC(2026, 11, 23, 12));
});

test('quotes, CDATA, comments, self-closing and incomplete elements are handled', () => {
  const { channels } = parse(guide(`
    <channel id="empty"/><channel id='one'><display-name>One</display-name></channel>
    <!-- ${show('one', '20261223110000', 'Commented out')} -->
    <programme channel="one" start="20261223120000" stop="20261223130000"/>
    <programme stop='20261223130000 +0330' note="a > b" start='20261223120000 +0330' channel='one'><title><![CDATA[Tom & <Jerry>]]></title></programme>
    <programme channel="one" start="bad" stop="20261223130000"><title>Bad time</title></programme>`), 10);
  assert.equal(channels.length, 1);
  assert.deepEqual(channels[0].items, [{ s: Date.UTC(2026, 11, 23, 8, 30), e: Date.UTC(2026, 11, 23, 9, 30), t: 'Tom & <Jerry>', d: '' }]);
});

test('cut-off, foreign and oversized guides are rejected', () => {
  assert.throws(() => parse(guide(show('a', '20261223120000', 'x')).slice(0, -20), 10), /Invalid XMLTV/);
  assert.throws(() => parse('<html><body>Not found</body></html>', 10), /Invalid XMLTV/);
  assert.throws(() => parse(guide(show('a', '20261223120000', 'x').repeat(3)), 2), RangeError);
});

test('channels that share a name are merged without changing each other', () => {
  const map = Object.create(null);
  const first = [{ s: 1 }, { s: 3 }];
  addChannels(map, [{ keys: ['a', 'shared'], items: first }, { keys: ['b', 'shared'], items: [{ s: 2 }] }]);
  assert.deepEqual(map.shared.map(item => item.s), [1, 2, 3]);
  assert.equal(map.a.length, 2);
  assert.equal(map.b.length, 1);
});

test('a guide crafted for slow matching at its end is still handled at once', () => {
  const started = Date.now();
  parse(`${guide(show('a', '20261223120000', 'x'))}<!--${'--><!--'.repeat(500)}x`, 10);
  assert.ok(Date.now() - started < 1000);
});
