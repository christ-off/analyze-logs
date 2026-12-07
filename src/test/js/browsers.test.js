import { describe, it, expect, vi } from 'vitest';
import { flushPromises } from './test-helpers.js';
import { Charts } from '../../main/resources/static/js/charts.js';

globalThis.Chart = vi.fn();

describe('browsers page', () => {
    it('requests the browser endpoints', async () => {
        document.head.innerHTML = `
            <meta name="cf-from" content="2026-01-01T00:00:00Z">
            <meta name="cf-to"   content="2026-01-31T00:00:00Z">
        `;
        document.body.innerHTML = '';
        const fetchMock = vi.fn().mockResolvedValue({ ok: true, json: () => Promise.resolve([]) });
        vi.stubGlobal('fetch', fetchMock);

        await import('../../main/resources/static/js/pages/browsers.js');
        await flushPromises();

        const urls = fetchMock.mock.calls.map(c => c[0]);
        expect(urls).toHaveLength(2);
        expect(urls[0]).toMatch(/^\/api\/browsers\/requests-per-day\?from=/);
        expect(urls[1]).toMatch(/^\/api\/browsers\/device-types\?from=/);
    });

    // A browser keeps its colour whatever order the rows come back in — the pie is sorted by count,
    // the timeline by day, so rank-based colours would repaint the same browser differently.
    it('colours each browser by name in both charts', async () => {
        document.head.innerHTML = `
            <meta name="cf-from" content="2026-01-01T00:00:00Z">
            <meta name="cf-to"   content="2026-01-31T00:00:00Z">
        `;
        document.body.innerHTML =
            '<canvas id="chartBrowserShare"></canvas>' +
            '<canvas id="chartDeviceShare"></canvas>' +
            '<canvas id="chartBrowserPerDay"></canvas>';
        const ChartMock = globalThis.Chart;
        ChartMock.getChart = vi.fn(() => null);
        ChartMock.mockClear();
        vi.stubGlobal('fetch', vi.fn().mockImplementation(url => Promise.resolve({
            ok: true,
            json: () => Promise.resolve(url.includes('device-types')
                ? [
                    { name: 'Desktop', count: 7 },
                    { name: 'Mobile', count: 3 },
                ]
                : [
                    // Safari leads on the first day but Chrome wins over the range — the pie sorts by
                    // count, the timeline lists names in first-seen order, so the two disagree on purpose.
                    { day: '2026-01-01', name: 'Safari', count: 1 },
                    { day: '2026-01-02', name: 'Chrome', count: 5 },
                    { day: '2026-01-02', name: 'Safari', count: 2 },
                ]),
        })));

        vi.resetModules();
        await import('../../main/resources/static/js/pages/browsers.js');
        await flushPromises();

        const byCanvas = Object.fromEntries(
            ChartMock.mock.calls.map(([ctx, cfg]) => [ctx.id, cfg]));

        expect(byCanvas.chartBrowserShare.type).toBe('pie');
        expect(byCanvas.chartBrowserShare.data.datasets[0].data).toEqual([5, 3]);
        expect(byCanvas.chartBrowserShare.data.datasets[0].backgroundColor)
            .toEqual([Charts.BROWSER_COLORS.Chrome, Charts.BROWSER_COLORS.Safari]);

        expect(byCanvas.chartDeviceShare.type).toBe('pie');
        expect(byCanvas.chartDeviceShare.data.labels).toEqual(['Desktop', 'Mobile']);
        expect(byCanvas.chartDeviceShare.data.datasets[0].backgroundColor)
            .toEqual([Charts.DEVICE_COLORS.Desktop, Charts.DEVICE_COLORS.Mobile]);

        expect(byCanvas.chartBrowserPerDay.type).toBe('bar');
        expect(byCanvas.chartBrowserPerDay.data.datasets.map(d => d.backgroundColor))
            .toEqual([Charts.BROWSER_COLORS.Safari, Charts.BROWSER_COLORS.Chrome]);
    });
});