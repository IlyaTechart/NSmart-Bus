const { chromium, executablePath } = require('./browser-tools.cjs');
const assert = require('node:assert/strict');

(async () => {
  const browser = await chromium.launch({ executablePath, headless: true });
  try {
    const page = await browser.newPage({ viewport: { width: 360, height: 740 }, isMobile: true });
    const errors = [];
    page.on('pageerror', error => errors.push(error.message));
    await require('./offline-ui.cjs')(page);
    await page.goto('http://localhost:8787/');
    await page.waitForSelector('.splash.gone', { state: 'attached' });
    await page.click('#statusToggle');
    await page.click('#filterGps');
    await page.reload();
    await page.waitForSelector('.splash.gone', { state: 'attached' });
    assert.equal(await page.getAttribute('#statusToggle', 'aria-expanded'), 'false');
    assert.equal(await page.getAttribute('#filterGps', 'aria-pressed'), 'true');
    await page.evaluate(() => {
      T.model.arrivals = async () => ({ list: [], at: Date.now() });
      T.ui.show('lines');
    });
    await page.fill('#lineSearch', '14');
    await page.click('#searchMode button:last-child');
    const [id, stop] = await page.evaluate(() =>
      Object.entries(T.model.stations).find(([, s]) => s.c && s.n && s.l?.length));
    for (const q of [stop.n.toLowerCase(), stop.c, stop.l[0]]) {
      await page.fill('#lineSearch', String(q));
      assert.equal(await page.locator('[data-stop="' + id + '"]').count(), 1);
    }
    await page.click('[data-stop="' + id + '"]');
    await page.waitForSelector('#sheet.open');
    assert.equal(await page.textContent('#sheetTitle'), stop.n);
    await page.evaluate(() => { T.ui.back(); T.ui.show('lines'); });
    await page.click('#searchMode button:first-child');
    assert.equal(await page.inputValue('#lineSearch'), '14');
    await page.evaluate(() => {
      T.model.ensureTables = async () => ({
        stale: true, fetched: Date.now(), options: [], lines: {}, vaziod: '2026-01-01'
      });
      T.ui.show('timetable');
    });
    await page.waitForSelector('#ttBody [role=status]');
    assert.deepEqual(errors, []);
    console.log('Stop search, preferences and saved timetable notice passed');
  } finally { await browser.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });
