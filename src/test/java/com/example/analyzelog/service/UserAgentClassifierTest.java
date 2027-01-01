package com.example.analyzelog.service;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class UserAgentClassifierTest {

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void overrideDataSource(DynamicPropertyRegistry registry) {
        String dbPath = tempDir.resolve("ua-classifier-test.db").toString();
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + dbPath);
        registry.add("app.db-path", () -> dbPath);
    }

    @Autowired
    private ReloadableClassifierService classifier;

    @ParameterizedTest
    @CsvSource({
        // AI crawlers
        "'Mozilla/5.0 AppleWebKit/537.36 (KHTML, like Gecko; compatible; ClaudeBot/1.0; +claudebot@anthropic.com)', ClaudeBot",
        "'Mozilla/5.0 AppleWebKit/537.36 (KHTML, like Gecko; compatible; Claude-SearchBot/1.0)', Claude-SearchBot",
        "'Mozilla/5.0 AppleWebKit/537.36 (KHTML, like Gecko; compatible; OAI-SearchBot/1.3)', OAI-SearchBot",
        "'Mozilla/5.0 AppleWebKit/537.36 (KHTML, like Gecko; compatible; PerplexityBot/1.0)', PerplexityBot",
        "'ImageBot/1.0 (compatible; research crawler; https://github.com/rom1504/img2dataset; opt-out: abuse@example.com;', img2dataset",
        "'Mozilla/5.0 (compatible; ExaSearchBot/1.0; https://crawler.exa.ai/)', ExaSearchBot",
        // Other bots
        "'webapp-mapper/0.1 (public technical analysis)', webapp-mapper",
        // SEO crawlers
        "'Mozilla/5.0 (compatible; AhrefsBot/7.0; +http://ahrefs.com/robot/)', AhrefsBot",
        "'Mozilla/5.0 (compatible; SemrushBot/7~bl; +http://www.semrush.com/bot.html)', SemrushBot",
        "'Mozilla/5.0 (compatible; SERankingBacklinksBot/1.0)', SERankingBot",
        "'Mozilla/5.0 (compatible; Barkrowler/0.9)', Barkrowler",
        "'Mozilla/5.0 (compatible; DotBot/1.2)', DotBot",
        "'Mozilla/5.0 (compatible; MJ12bot/v2.0.5)', MJ12bot",
        "'Mozilla/5.0 (compatible; DataForSeoBot/1.0; +https://dataforseo.com/dataforseo-bot)', DataForSeoBot",
        "'Mozilla/5.0 (compatible; SEOJuice-SearchBot/1.0; +https://seojuice.io/bot)', SEOJuice",
        "'GoldorankBot/1.0 (+https://www.monitorank.com/bot)', GoldorankBot",
        "'Mozilla/5.0 (compatible; SiteAuditBot/0.97; +http://www.semrush.com/bot.html)', Semrush SiteAuditBot",
        "'SemrushDocResearchBot/1.0', SemrushDocResearchBot",
        "'PoweredByBot/1.0 (+https://poweredby.keywordseverywhere.com/bot)', KeywordsEverywhere",
        "'Mozilla/5.0 (compatible; RanksaysBot/1.0; +https://www.ranksays.com/bot)', RanksaysBot",
        "'NautemoBot/1.0 (audit SEO)', NautemoBot",
        "'Mozilla/5.0 (keys-so-bot)', keys.so",
        "'Mozilla/5.0 (compatible; Bytespider; spider-feedback@bytedance.com)', Bytespider",
        "'Mozilla/5.0 (Linux; Android 5.0) AppleWebKit/537.36 (KHTML, like Gecko) Mobile Safari/537.36 (compatible; Bytespider; https://zhanzhang.toutiao.com/)', Bytespider",
        "'meta-webindexer/1.1 ( https://developers.facebook.com/docs/sharing/webmasters/crawler)', meta-webindexer",
        "'meta-externalagent/1.1 ( https://developers.facebook.com/docs/sharing/webmasters/crawler)', meta-externalagent",
        // AI crawlers (OpenAI)
        "'Mozilla/5.0 AppleWebKit/537.36 (KHTML, like Gecko; compatible; GPTBot/1.3; https://openai.com/gptbot)', GPTBot",
        "'Mozilla/5.0 AppleWebKit/537.36 (KHTML, like Gecko; compatible; ChatGPT-User/1.0; https://openai.com/bot)', ChatGPT-User",
        // Search bots
        "'Mozilla/5.0 (compatible; ibou-search/2.0; https://ibou.com/crawlers.html)', ibou-search",
        "'WoxaSearch/1.0 ( https://woxa.com/bot)', WoxaSearch",
        "'Mozilla/5.0 (compatible; intelx.io_bot https://intelx.io)', IntelX",
        "'Mozilla/5.0 AppleWebKit/537.36 (KHTML, like Gecko; compatible; Amazonbot/0.1; https://developer.amazon.com/support/amazonbot) Chrome/119.0.6045.214 Safari/537.36', Amazonbot",
        "'Mozilla/5.0 (compatible; Applebot/0.1; http://www.apple.com/go/applebot)', Applebot",
        "'Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)', Googlebot",
        "'Mozilla/5.0 (Windows NT 5.1; rv:11.0) Gecko Firefox/11.0 (via ggpht.com GoogleImageProxy)', Google ImageProxy",
        "'FeedFetcher-Google; (+http://www.google.com/feedfetcher.html)', Google FeedFetcher",
        "'Mozilla/5.0 AppleWebKit/537.36 (compatible; bingbot/2.0)', Bingbot",
        "'Mozilla/5.0 (compatible; YandexBot/3.0)', YandexBot",
        "'Mozilla/5.0 (compatible; Baiduspider/2.0)', Baiduspider",
        "'DuckDuckBot/1.1', DuckDuckBot",
        "'Mozilla/5.0 (compatible; xAI-SearchBot/1.0; https://x.ai)', xAI-SearchBot",
        "'Mozilla/5.0 (compatible; Qwantbot/1.0)', Qwantbot",
        "'Mozilla/5.0 (compatible; SeznamBot/4.0; https://o-seznam.cz/napoveda/vyhledavani/en/seznambot-crawler/)', SeznamBot",
        // Security scanners
        "'Mozilla/5.0 (compatible; WellKnownBot/0.1)', WellKnownBot",
        "'Mozilla/5.0 (compatible; CensysInspect/1.1)', Censys Scanner",
        "'Hello from Palo Alto Networks, find out more about our scans', Palo Alto Scanner",
        "'visionheight.com/scan Mozilla/5.0', VisionHeight Scanner",
        "'2ip bot/1.1 (+https://2ip.io)', 2ip Scanner",
        // Other bots
        "'Linkwarden (Server-Side Fetch)', Linkwarden",
        "'SpiderLing (a Web spider for linguistics) http://nlp.fi.muni.cz/projekty/spiderling/', SpiderLing",
        "'Mozilla/5.0 (compatible; SketchEngine; +https://www.sketchengine.eu/)', SketchEngine",
        // Feed readers
        "'Feedly/1.0 (+http://www.feedly.com/fetcher.html)', Feedly",
        "'Feedbin feed-id:2878303 - 1 subscribers', Feedbin",
        "'Reeder/5050102 CFNetwork/3860.500.112 Darwin/25.4.0', Reeder",
        "'FreshRSS/1.28.1 (Linux; https://freshrss.org)', FreshRSS",
        "'NewsBlur Feed Fetcher - 1 subscriber', NewsBlur",
        "'rss-parser', rss-parser",
        "'sfFeedReader/0.9', sfFeedReader",
        "'Mozilla/5.0 (feeder.co; Macintosh) AppleWebKit/537.36', Feeder",
        "'flus/2.3.1 (https://app.flus.fr/about)', Flus",
        "'wp.com feedbot/1.0', WP.com FeedBot",
        "'Mozilla/5.0 (compatible; Miniflux/2.3.3; https://miniflux.app)', Miniflux",
        "'SpaceCowboys Android RSS Reader / 2.25.0(4191)', SpaceCowboys",
        "'Mozilla/4.0 (compatible; ms-office; MSOffice 16)', Microsoft Office",
        // Fediverse — every client classifies under the single 'Fediverse' label
        "'http.rb/5.1.1 (Mastodon/4.2.17; +https://mastodon.example.org/)', Fediverse",
        "'Misskey/2025.4.6 (https://example.com)', Fediverse",
        "'Friendica/2026.05 DatabaseVersion/1595 Request/SiteInfo/1 https://friendica.me', Fediverse",
        "'Catodon/26.5.0-dev.0 ( https://social.agnos.is)', Fediverse",
        "'Catodon (like Discordbot)', Fediverse",
        "'Sharkey (like Discordbot)', Fediverse",
        "'PieFed/1.9.3; https://hell.cloud', Fediverse",
        "'welley/1.0', Fediverse",
        "'welley/1.0 bot', Fediverse",
        "'Kult 0.1.0-alpha.94.151-gc0abc0e6; https://skinheads.social <admin@skinheads.social>', Fediverse",
        "'https://fedizen.net - Bonfire federation', Fediverse",
        "'Iceshrimp/2023.12.14 (https://peculiar.florist)', Fediverse",
        "'Firefish/20240630 (https://firefish.lol/)', Fediverse",
        "'SummalyBot/5.2.5', Fediverse",
        "'got (https://github.com/sindresorhus/got)', Fediverse",
        "'Mozilla/5.0 (compatible; preview) Summerflare/1 ( https://github.com/misskey-dev/summerflare)', Fediverse",
        "'Yumechi-no-Kuni-Proxy-Worker (+https://forge.yumechi.jp)', Yumechi Proxy",
        // Social
        "'facebookexternalhit/1.1', Facebook",
        // Apps
        "'Mozilla/5.0 (Windows NT 10.0) AppleWebKit/537.36 obsidian/1.6.5 Chrome/124.0 Electron/30 Safari/537.36', Obsidian",
        "'Mozilla/5.0 (iPhone) AppleWebKit/605.1.15 GSA/414.0 Mobile/15E148 Safari/604.1', Google Search App",
        "'okhttp/5.3.0', okhttp",
        "'Go-http-client/1.1', Go HTTP client",
        // Headless — must win over generic Chrome rule
        "'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 HeadlessChrome/138.0 Safari/537.36', HeadlessChrome",
        // Real browsers
        "'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36', 'Chrome / Windows'",
        "'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 Chrome/139.0.0.0 Safari/537.36', 'Chrome / macOS'",
        "'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/145.0.0.0 Safari/537.36', 'Chrome / Linux'",
        "'Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/146.0.0.0 Mobile Safari/537.36', 'Chrome / Android'",
        "'Mozilla/5.0 (iPhone; CPU iPhone OS 16_7_1 like Mac OS X) AppleWebKit/537.36 (KHTML, like Gecko) CriOS/137.0.7151.171 Mobile/15E148 Safari/537.36', 'Chrome / iPhone'",
        "'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/146.0.0.0 Safari/537.36 Edg/146.0.0.0', 'Edge / Windows'",
        "'Mozilla/5.0 (X11; Linux x86_64; rv:147.0) Gecko/20100101 Firefox/147.0', 'Firefox / Linux'",
        "'Mozilla/5.0 (iPhone; CPU iPhone OS 18_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) FxiOS/122.0 Mobile/15E148 Safari/605.1.15', 'Firefox / iPhone'",
        "'Mozilla/5.0 (iPhone; CPU iPhone OS 27_2_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) QwantMobile/6.9.0 Mobile/15E148 Safari/604.1', 'Qwant / iPhone'",
        "'Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:149.0) Gecko/20100101 Firefox/149.0', 'Firefox / Windows'",
        "'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.4 Safari/605.1.15', 'Safari / macOS'",
        "'Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15 Version/26.4 Mobile/15E148 Safari/604.1', 'Safari / iPhone'",
        // Embedded WebKit views and favicon fetcher
        "'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko)', 'WebView / macOS'",
        "'Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148', 'WebView / iPhone'",
        "'Mozilla/5.0 (iPad; CPU OS 18_7 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148', 'WebView / iPad'",
        "'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Safari', 'Favicon Fetcher'",
        "'Mozilla/5.0 (iPad; CPU OS 18_7 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Safari', 'Favicon Fetcher'",
        "'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36', Unknown",
        // No user agent
        "'', '(no user agent)'",
        "'   ', '(no user agent)'"
    })
    void classifiesCorrectly(String ua, String expected) {
        assertEquals(expected, classifier.classify(ua));
    }

    @ParameterizedTest
    @NullSource
    void classifiesNull(String ua) {
        assertEquals("(no user agent)", classifier.classify(ua));
    }
}
