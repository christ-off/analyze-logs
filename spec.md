# Log file specification

The tool ingests **CloudFront standard access logs** from S3 and stores one row per request in the
`cloudfront_logs` SQLite table (`logs.db`). This document describes the input file, each field read
from it, and how it maps to the database.

## Input files

- Source: S3 bucket/prefix configured in `application.yml` (`bucket`, `prefix`), listed by `S3LogFetcher`.
- Objects ending in `.gz` are gunzipped; content is read as UTF-8.
- Each object already ingested is recorded in `fetched_files` (`s3_key`) and not fetched again.
- Two formats are accepted, detected per file (`CloudFrontLogParser.parse`):
  - **TSV**: if any line starts with `#Fields:`. Tab-separated; the `#Fields:` line names the columns
    and their order; `#Version:` lines and blank lines are ignored. Lines before `#Fields:` are skipped.
  - **JSON lines**: otherwise. One JSON object per line, keys are the field names below; all values
    are read as strings. Blank lines are ignored.
- A line that fails to parse is logged as a warning and skipped; it does not abort the file.
- Rows with `cs-protocol` = `http` are dropped (only HTTPS requests are kept).
- Unknown fields in the file are ignored. A field missing from the file reads as null.
- `-` means "no value" in CloudFront logs; it is converted to `NULL` for the fields marked *dash→NULL*.

## Fields read from the log

| Log field | Type in log | Stored as | Handling |
|---|---|---|---|
| `date` | `YYYY-MM-DD` (UTC) | `timestamp` | Combined with `time`. **Required**: a row without a valid date/time is skipped. |
| `time` | `HH:MM:SS` (UTC) | `timestamp` | See above. |
| `x-edge-location` | string, e.g. `CDG52-P1` | `edge_location` | Stored as-is. |
| `c-ip` | IPv4 or IPv6 | `client_ip` | Stored as-is. |
| `cs-method` | HTTP method | `method` | Stored as-is. |
| `cs-uri-stem` | path, no query string | `uri_stem` | Stored as-is. |
| `sc-status` | integer | `status` | Parsed as int; `-` or non-numeric becomes `0`. |
| `cs(Referer)` | URL | `referer` | *dash→NULL*. |
| `cs(User-Agent)` | URL-encoded string | `user_agent` | *dash→NULL*; URL-decoded (UTF-8). If decoding fails, the raw value is kept. |
| `x-edge-result-type` | `Hit`, `RefreshHit`, `Miss`, `LimitExceeded`, `CapacityExceeded`, `Error`, `Redirect` | `edge_result_type` | Stored as-is. |
| `x-edge-response-result-type` | same values, as sent to the client | `edge_response_result_type` | Stored as-is. |
| `x-edge-detailed-result-type` | e.g. `Hit`, `Miss`, `OriginShieldHit`, `ClientCommError`, `InvalidRequest`, `AbortedOrigin`… | `edge_detailed_result_type` | Stored as-is. |
| `sc-content-type` | MIME type | `content_type` | *dash→NULL*. |
| `c-country` | ISO 3166-1 alpha-2 | `country` | Stored as-is. |
| `asn` | AS number | `asn` | *dash→NULL*. Only present in logs since 2026-11-11 22:00 UTC; earlier rows have no value. |
| `cs-protocol` | `http` / `https` | not stored | Used only to drop `http` rows. |

Other CloudFront fields (`cs-host`, `cs-bytes`, `sc-bytes`, `time-taken`, `time-to-first-byte`,
`x-edge-request-id`, `x-host-header`, `cs-protocol-version`, …) are not read and not stored.
`cs-protocol-version`, `time-to-first-byte` and `edge_location_iata` were once stored and have since
been dropped (changelog 013, 019, 020, 050).

## Database row: `cloudfront_logs`

| Column | SQLite type | Nullable | Description |
|---|---|---|---|
| `id` | INTEGER, PK autoincrement | no | Surrogate key. |
| `timestamp` | TEXT | no | UTC instant, fixed-width millisecond ISO-8601, e.g. `2026-09-26T08:11:08.000Z`. Fixed width keeps string order equal to chronological order (`TimestampFormat`). Logs have 1-second resolution, so milliseconds are always `.000`. |
| `edge_location` | TEXT | yes | CloudFront edge that served the request. |
| `client_ip` | TEXT | yes | Client IP address. |
| `method` | TEXT | yes | HTTP method. |
| `uri_stem` | TEXT | yes | Requested path, without query string. |
| `status` | INTEGER | yes | HTTP status returned to the client; `0` if unknown. |
| `referer` | TEXT | yes | Referer header, NULL if absent. |
| `user_agent` | TEXT | yes | Decoded User-Agent header, NULL if absent. |
| `edge_result_type` | TEXT | yes | How the edge classified the request after it was served. |
| `edge_response_result_type` | TEXT | yes | How the edge classified the response before sending it. |
| `edge_detailed_result_type` | TEXT | yes | Detailed result type. |
| `content_type` | TEXT | yes | Response `Content-Type`, NULL if absent. |
| `country` | TEXT | yes | Client country code. |
| `ua_name` | TEXT | yes | **Derived, not in the log.** Label from classifying `user_agent` against the `static_ua` rules (`UserAgentClassifier`). Recomputed by changelog migrations when rules change. |
| `asn` | TEXT | yes | Client AS number; NULL/empty before 2026-11-11 22:00 UTC. Joins to `asn_info.asn`. |

Indexes: `user_agent`; `(client_ip, user_agent)`; `timestamp`; `ua_name`; `(asn, timestamp)`.

## Related tables

- `fetched_files(s3_key PK, fetched_at)`: S3 objects already ingested; `fetched_at` is an ISO-8601 UTC time.
- `asn_info(asn PK, handle, name, country_code, category)`: ASN names and categories, loaded on demand.
- `static_ua`, `static_referer`: classification rules; `robots_rules`: parsed `robots.txt` groups.

## Retention

Rows older than the configured number of months are deleted (`LogRepository.deleteOldLogs`), based on
`timestamp`.

## Example

TSV (header abbreviated):

```
#Version: 1.0
#Fields: date time x-edge-location c-ip cs-method cs-uri-stem sc-status cs(Referer) cs(User-Agent) x-edge-result-type x-edge-response-result-type x-edge-detailed-result-type sc-content-type c-country asn cs-protocol
2026-09-26	08:11:08	CDG52-P1	203.0.113.7	GET	/index.html	200	-	Mozilla/5.0%20(X11;%20Linux)	Hit	Hit	Hit	text/html	FR	64496	https
```

becomes a row with `timestamp=2026-09-26T08:11:08.000Z`, `referer=NULL`,
`user_agent='Mozilla/5.0 (X11; Linux)'`, `status=200`, `country='FR'`, `asn='64496'`, plus a derived `ua_name`.
