const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const read = file => fs.readFileSync(path.resolve(__dirname, '..', file), 'utf8').replace(/\r\n/g, '\n');
const app = read('renderer/app.js');

test('parser keeps the honest x-geo, x-not24x7 and x-drm attributes', () => {
  assert.match(app, /geoBlocked: attrs\['x-geo'\] === '1'/);
  assert.match(app, /not24x7: attrs\['x-not24x7'\] === '1'/);
  assert.match(app, /drmFlag: attrs\['x-drm'\] === '1'/);
});

test('geo detection prefers the structured attribute over the name marker', () => {
  assert.match(app, /if \(ch\.geoBlocked === true\) return true;/);
});

test('list rows show geo, not-24/7 and DRM badges in both languages', () => {
  assert.match(app, /isNot24x7\(ch\) \? `<span class="badge-geo"/);
  assert.match(app, /isDrmFlagged\(ch\) \? `<span class="badge-geo"/);
  assert.match(app, /'محدودیت جغرافیایی':'Geo-blocked'/);
  assert.match(app, /'پخش ۲۴ ساعته ندارد':'Not 24\/7'/);
});

test('new-channel badge comes from the x-new attribute', () => {
  assert.match(app, /isNew: attrs\['x-new'\] === '1'/);
  assert.match(app, /ch\.isNew === true \? `<span class="badge-new"/);
});
