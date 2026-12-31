use serde::Serialize;

#[derive(Serialize)]
struct Rule {
    trigger: Trigger,
    action: Action,
}

#[derive(Serialize)]
struct Trigger {
    #[serde(rename = "url-filter")]
    url_filter: &'static str,
    #[serde(rename = "url-filter-is-case-sensitive", skip_serializing_if = "Option::is_none")]
    case_sensitive: Option<bool>,
}

#[derive(Serialize)]
struct Action {
    #[serde(rename = "type")]
    action_type: &'static str,
}

fn block(url_filter: &'static str) -> Rule {
    Rule {
        trigger: Trigger {
            url_filter,
            case_sensitive: Some(false),
        },
        action: Action {
            action_type: "block",
        },
    }
}

/// Generates a valid Apple WebKit `WKContentRuleList` JSON array blocking all ad servers,
/// ad tracking endpoints, and Shorts reel APIs from `YTProWebViewClient.java`.
/// Uses only WebKit's strict content-blocker regex subset (no `|` alternation or lookarounds).
pub fn content_rules_json() -> String {
    let rules = vec![
        // Ad & tracking domains (suffix match; WebKit URLs always include `/` after host)
        block(r"^https?://([a-z0-9-]+\.)?doubleclick\.net[:/?]"),
        block(r"^https?://([a-z0-9-]+\.)?googlesyndication\.com[:/?]"),
        block(r"^https?://([a-z0-9-]+\.)?googleadservices\.com[:/?]"),
        block(r"^https?://([a-z0-9-]+\.)?google-analytics\.com[:/?]"),
        block(r"^https?://([a-z0-9-]+\.)?adservice\.google\.com[:/?]"),
        // Exact host match
        block(r"^https?://imasdk\.googleapis\.com[:/?]"),
        // Ad paths & query parameters
        block(r"^https?://[^/]+/pagead/"),
        block(r"^https?://[^/]+/api/stats/ads"),
        block(r"^https?://[^/]+/ptracking"),
        block(r"/get_midroll_"),
        block(r"^https?://[^/]+/youtubei/v1/log_event"),
        block(r"/ad_break"),
        block(r"[?&]ad_type="),
        // Shorts feed/player APIs
        block(r"/youtubei/v1/reel"),
        block(r"/reel/reel_"),
    ];
    serde_json::to_string(&rules).unwrap_or_else(|_| "[]".to_string())
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::Value;

    #[test]
    fn content_rules_is_valid_wk_content_rule_list() {
        let json = content_rules_json();
        let parsed: Value = serde_json::from_str(&json).expect("valid JSON");
        let arr = parsed.as_array().expect("JSON array");
        assert_eq!(arr.len(), 15);

        let mut filters = Vec::new();
        for rule in arr {
            let obj = rule.as_object().expect("rule object");
            let trigger = obj.get("trigger").and_then(Value::as_object).expect("trigger");
            let url_filter = trigger
                .get("url-filter")
                .and_then(Value::as_str)
                .expect("url-filter string");
            assert!(!url_filter.is_empty());
            // Ensure WebKit-compatible regex (no lookarounds, alternation, or brace quantifiers).
            assert!(!url_filter.contains("(?<"));
            assert!(!url_filter.contains("(?="));
            assert!(!url_filter.contains("(?!"));
            assert!(!url_filter.contains('|'));
            assert!(!url_filter.contains('{'));
            assert!(!url_filter.contains('}'));
            filters.push(url_filter);

            let action = obj.get("action").and_then(Value::as_object).expect("action");
            assert_eq!(action.get("type").and_then(Value::as_str), Some("block"));
        }

        let joined = filters.join("\n");
        let required = [
            r"doubleclick\.net",
            r"googlesyndication\.com",
            r"googleadservices\.com",
            r"google-analytics\.com",
            r"imasdk\.googleapis\.com",
            r"adservice\.google\.com",
            "/pagead/",
            "/api/stats/ads",
            "/ptracking",
            "/get_midroll_",
            "/youtubei/v1/log_event",
            "/ad_break",
            "ad_type=",
            "/youtubei/v1/reel",
            "/reel/reel_",
        ];
        for needle in required {
            assert!(joined.contains(needle), "missing rule for {}", needle);
        }
    }
}
