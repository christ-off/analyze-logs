'use strict';

import { initRefresh } from './refresh.js';
import { buildBaseParams, escapeHtml, stackedBar, uaRequestsUrl, loadSimpleTable } from './utils.js';
import { loadUaChart } from './dashboard-charts.js';

export function loadBrowserConfigFetches() {
    const p = buildBaseParams({});
    loadSimpleTable('/api/browser-config?' + p, 'browserConfigTable', 3, b => `<tr>
        <td><a href="${uaRequestsUrl(b.name)}">${escapeHtml(b.name)}</a></td>
        <td class="text-end">${b.otherRequests.toLocaleString()}</td>
        <td class="align-middle px-2">${stackedBar(b, null)}</td>
    </tr>`, 'No browser UAs fetched site config files in the selected date range.');
}

// Shared by the three robots.txt sections: a UA/count/stacked-bar table keyed by `userAgent`.
function loadUaStatsTable(url, tbodyId, emptyMsg) {
    loadSimpleTable(url, tbodyId, 3, b => `<tr>
        <td><a href="${uaRequestsUrl(b.userAgent)}">${escapeHtml(b.userAgent)}</a></td>
        <td class="text-end">${b.count.toLocaleString()}</td>
        <td class="align-middle px-2">${stackedBar(b, null)}</td>
    </tr>`, emptyMsg);
}

export function loadDisobedientSection() {
    const p = buildBaseParams({});
    loadUaStatsTable('/api/robots-disobedient?' + p, 'disobedientBotsTable',
        'No disobedient bots found. Try refreshing robots.txt first.');
}

export function loadObedientSection() {
    const p = buildBaseParams({});
    loadUaStatsTable('/api/robots-obedient?' + p, 'obedientBotsTable',
        'No obedient bots found. Try refreshing robots.txt first.');
}

export function loadRobotsSkippedBots() {
    const p = buildBaseParams({});
    loadUaStatsTable('/api/robots-skipped?' + p, 'robotsSkippedTable',
        'No bots skipping robots.txt found for the selected date range.');
}

export function initRobotsRefresh() {
    const btn = document.getElementById('refreshRobotsBtn');
    if (!btn) return;
    btn.addEventListener('click', () => {
        btn.disabled = true;
        btn.textContent = 'Refreshing…';
        fetch('/api/robots-refresh')
            .then(r => r.text())
            .then(msg => {
                const el = document.getElementById('robotsRefreshedAt');
                if (el) el.textContent = msg;
                loadDisobedientSection();
                loadObedientSection();
            })
            .catch(() => {
                const el = document.getElementById('robotsRefreshedAt');
                if (el) el.textContent = 'Refresh failed';
            })
            .finally(() => {
                btn.disabled = false;
                btn.textContent = 'Refresh Robots';
            });
    });
}

export function loadAllCharts() {

    const p = buildBaseParams({});
    loadUaChart('chartTopSearchBots', `top-search-bots?${p}`);
    loadUaChart('chartTopAiBots', `top-ai-bots?${p}`);
    loadUaChart('chartTopOtherBots', `top-other-bots?${p}`);
    loadBrowserConfigFetches();
    loadDisobedientSection();
    loadObedientSection();
    loadRobotsSkippedBots();
}

loadAllCharts();

initRobotsRefresh();
initRefresh(loadAllCharts);
