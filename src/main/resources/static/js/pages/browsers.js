'use strict';

import { Charts } from '../charts.js';
import { buildBaseParams } from '../utils.js';
import { initRefresh } from '../refresh.js';

export function loadBrowserCharts() {
    const p = buildBaseParams({});
    Charts.loadChart(`browsers/shares?${p}`, d => Charts.pie('chartBrowserShare', d, Charts.BROWSER_COLORS));
    Charts.loadChart(`browsers/requests-per-day?${p}`, d => Charts.stackedBarByDayCategory('chartBrowserPerDay', d, Charts.BROWSER_COLORS));
}

loadBrowserCharts();
initRefresh(loadBrowserCharts);