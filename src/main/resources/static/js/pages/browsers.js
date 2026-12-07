'use strict';

import { Charts } from '../charts.js';
import { buildBaseParams } from '../utils.js';
import { initRefresh } from '../refresh.js';

export function loadBrowserCharts() {
    const p = buildBaseParams({});
    // One query feeds both charts: the pie is the per-browser sum of the same daily rows.
    Charts.loadChart(`browsers/requests-per-day?${p}`, d => {
        Charts.stackedBarByDayCategory('chartBrowserPerDay', d, Charts.BROWSER_COLORS);
        const totals = new Map();
        for (const row of d) totals.set(row.name, (totals.get(row.name) ?? 0) + row.count);
        Charts.pie('chartBrowserShare',
            [...totals].map(([name, count]) => ({ name, count })).sort((a, b) => b.count - a.count),
            Charts.BROWSER_COLORS);
    });
}

loadBrowserCharts();
initRefresh(loadBrowserCharts);