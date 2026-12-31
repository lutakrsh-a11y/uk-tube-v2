use std::sync::OnceLock;

use regex_lite::Regex;
use serde::Serialize;

use crate::words::{UK_CATS, UK_FUN, UK_HARD, UK_STUDY};

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct ClassifyResult {
    pub kind: &'static str,
    pub word: String,
    pub category: String,
    pub blocked: bool,
}

impl ClassifyResult {
    pub fn unverified() -> Self {
        Self {
            kind: "unverified",
            word: String::new(),
            category: String::new(),
            blocked: true,
        }
    }
}

/// Exact port of JS `new RegExp('(?<![a-z0-9])(?:' + sortedByLenDesc.map(esc).join('|') + ')(?![a-z0-9])', 'i')`.
struct WordMatcher {
    buckets: Vec<Vec<String>>,
}

#[inline]
fn is_ascii_alnum(b: u8) -> bool {
    b.is_ascii_lowercase() || b.is_ascii_digit()
}

impl WordMatcher {
    fn from_slices(slices: &[&[&str]]) -> Self {
        let mut buckets: Vec<Vec<String>> = vec![Vec::new(); 256];
        for slice in slices {
            for &raw in *slice {
                let lower = raw.to_lowercase();
                if lower.is_empty() {
                    continue;
                }
                let first = lower.as_bytes()[0] as usize;
                let bucket = &mut buckets[first];
                if !bucket.iter().any(|existing| existing == &lower) {
                    bucket.push(lower);
                }
            }
        }
        for bucket in &mut buckets {
            bucket.sort_by(|a, b| b.len().cmp(&a.len()).then_with(|| a.cmp(b)));
        }
        Self { buckets }
    }

    fn find(&self, lower_text: &str) -> Option<&str> {
        let bytes = lower_text.as_bytes();
        let len = bytes.len();
        for (idx, _) in lower_text.char_indices() {
            if idx > 0 && is_ascii_alnum(bytes[idx - 1]) {
                continue;
            }
            let bucket = &self.buckets[bytes[idx] as usize];
            if bucket.is_empty() {
                continue;
            }
            let rem = &bytes[idx..];
            for candidate in bucket {
                let cb = candidate.as_bytes();
                let clen = cb.len();
                if rem.len() >= clen && &rem[..clen] == cb {
                    let end = idx + clen;
                    if end == len || !is_ascii_alnum(bytes[end]) {
                        return Some(candidate.as_str());
                    }
                }
            }
        }
        None
    }
}

struct CompiledClassifier {
    hard: WordMatcher,
    study: WordMatcher,
    cats: Vec<(&'static str, WordMatcher)>,
    ep_regexes: Vec<Regex>,
}

impl CompiledClassifier {
    fn new() -> Self {
        let hard = WordMatcher::from_slices(&[UK_HARD]);
        let study = WordMatcher::from_slices(&[UK_STUDY]);
        let mut cats = Vec::with_capacity(UK_CATS.len());
        for c in UK_CATS {
            let matcher = if c.extends_fun {
                WordMatcher::from_slices(&[UK_FUN, c.words])
            } else {
                WordMatcher::from_slices(&[c.words])
            };
            cats.push((c.id, matcher));
        }
        let ep_regexes = [
            r"(?i)\bs\d{1,2}\s?e\d{1,3}\b",
            r"(?i)\bep(?:isode)?\s?\d{1,4}\b",
            r"(?i)\bseason\s?\d{1,2}\b",
        ]
        .iter()
        .filter_map(|p| Regex::new(p).ok())
        .collect();
        Self {
            hard,
            study,
            cats,
            ep_regexes,
        }
    }
}

fn compiled() -> &'static CompiledClassifier {
    static INSTANCE: OnceLock<CompiledClassifier> = OnceLock::new();
    INSTANCE.get_or_init(CompiledClassifier::new)
}

fn map_yt_category(yt_category: &str) -> Option<&'static str> {
    match yt_category.trim().to_ascii_lowercase().as_str() {
        "music" => Some("songs"),
        "gaming" => Some("gaming"),
        "comedy" => Some("comedy"),
        "entertainment" => Some("other"),
        "film & animation" => Some("movies"),
        "sports" => Some("other"),
        "trailers" => Some("movies"),
        _ => None,
    }
}

/// Strict fail-closed study-only whitelist:
/// 1. Hard blocks (UK_HARD) ALWAYS block.
/// 2. All distraction categories (UK_CATS + UK_FUN + episode regexes + blocked YT categories)
///    ALWAYS block — study keywords CANNOT override distraction keywords, and free time is disabled.
/// 3. Only if steps 1 & 2 pass AND text matches UK_STUDY -> allowed (`blocked: false`).
/// 4. Everything else -> `unverified` (`blocked: true`).
pub fn classify_with_cat(
    text: &str,
    yt_category: &str,
    _locked_cats: &[String],
    _free_left: i32,
) -> ClassifyResult {
    if text.trim().is_empty() && yt_category.trim().is_empty() {
        return ClassifyResult::unverified();
    }

    let c = compiled();
    let lower = text.to_lowercase();

    // 1. Hard blocks ALWAYS win.
    if !lower.is_empty() {
        if let Some(w) = c.hard.find(&lower) {
            return ClassifyResult {
                kind: "hard",
                word: w.to_string(),
                category: String::new(),
                blocked: true,
            };
        }

        // 2. All distraction categories ALWAYS block (before UK_STUDY check!).
        for (cat_id, matcher) in &c.cats {
            if let Some(w) = matcher.find(&lower) {
                return ClassifyResult {
                    kind: "soft",
                    word: w.to_string(),
                    category: (*cat_id).to_string(),
                    blocked: true,
                };
            }
        }

        // 3. Episode / season regexes ALWAYS block under "movies".
        for rx in &c.ep_regexes {
            if let Some(m) = rx.find(&lower) {
                return ClassifyResult {
                    kind: "soft",
                    word: m.as_str().to_string(),
                    category: "movies".to_string(),
                    blocked: true,
                };
            }
        }
    }

    // 4. YouTube non-study category ALWAYS blocks (before UK_STUDY check!).
    if let Some(mapped_cat) = map_yt_category(yt_category) {
        return ClassifyResult {
            kind: "soft",
            word: yt_category.trim().to_lowercase(),
            category: mapped_cat.to_string(),
            blocked: true,
        };
    }

    // 5. Study whitelist: allowed ONLY if clean AND explicitly matches UK_STUDY.
    if !lower.is_empty() {
        if let Some(w) = c.study.find(&lower) {
            return ClassifyResult {
                kind: "study",
                word: w.to_string(),
                category: String::new(),
                blocked: false,
            };
        }
    }

    // 6. Fail-closed default: block anything not verified as study.
    ClassifyResult::unverified()
}

pub fn classify(text: &str, locked_cats: &[String], free_left: i32) -> ClassifyResult {
    classify_with_cat(text, "", locked_cats, free_left)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn all_cats() -> Vec<String> {
        UK_CATS.iter().map(|c| c.id.to_string()).collect()
    }

    #[test]
    fn hard_overrides_study_and_free_time() {
        let cats = all_cats();
        let r = classify("NCERT Biology Class 12 One Shot Lecture", &cats, 1200);
        assert_eq!(r.kind, "hard");
        assert!(r.blocked);
        assert!(r.word.contains("biology"));

        let r2 = classify("Phonk Physics Study Mix", &cats, 1200);
        assert_eq!(r2.kind, "hard");
        assert!(r2.blocked);
        assert_eq!(r2.word, "phonk");

        let r3 = classify("Calculus #shorts", &cats, 1200);
        assert_eq!(r3.kind, "hard");
        assert!(r3.blocked);
        assert_eq!(r3.word, "#shorts");

        // NEET Biology is still hard-blocked, while JEE/NEET Physics is allowed!
        let r_bio = classify("NEET Biology Human Reproduction One Shot", &cats, 0);
        assert_eq!(r_bio.kind, "hard");
        assert!(r_bio.blocked);

        let r_phys = classify("Electrostatics One Shot JEE/NEET Physics Class 12", &cats, 0);
        assert_eq!(r_phys.kind, "study");
        assert!(!r_phys.blocked);
    }

    #[test]
    fn default_blocks_unverified_content() {
        let none: Vec<String> = vec![];
        // Random non-study video with no blacklisted word -> BLOCKED as unverified!
        let r = classify("Random lifestyle afternoon cafe chat", &none, 1200);
        assert_eq!(r.kind, "unverified");
        assert!(r.blocked);

        // Biography has no UK_STUDY match -> BLOCKED as unverified (and NOT falsely hard-blocked as "bio").
        let r2 = classify("Albert Einstein biography documentary", &none, 0);
        assert_eq!(r2.kind, "unverified");
        assert!(r2.blocked);

        // Empty text -> BLOCKED.
        let r3 = classify("", &none, 0);
        assert_eq!(r3.kind, "unverified");
        assert!(r3.blocked);
    }

    #[test]
    fn distraction_always_beats_study_keywords() {
        let none: Vec<String> = vec![];
        // Even with empty locked_cats and fake free_left=1200, distraction keywords win!
        let r = classify("Physics song revision chapter 1", &none, 1200);
        assert_eq!(r.kind, "soft");
        assert_eq!(r.category, "songs");
        assert!(r.blocked);

        let r2 = classify_with_cat("Electrostatics numericals", "Music", &none, 1200);
        assert_eq!(r2.kind, "soft");
        assert_eq!(r2.category, "songs");
        assert!(r2.blocked);

        let r3 = classify("GTA 5 Explained Full Course Learn", &none, 1200);
        assert_eq!(r3.kind, "soft");
        assert_eq!(r3.category, "gaming");
        assert!(r3.blocked);

        let r4 = classify_with_cat("Chemistry Lecture", "Entertainment", &none, 1200);
        assert_eq!(r4.kind, "soft");
        assert!(r4.blocked);
    }

    #[test]
    fn legitimate_study_content_is_allowed() {
        let cats = all_cats();
        for sample in [
            "Class 12 Physics Electrostatics One Shot CBSE RBSE",
            "NCERT Class 12 Maths Integration Exercise 7.1 Solutions",
            "Organic Chemistry Class 12 Haloalkanes and Haloarenes Revision",
            "Hindi Vyakaran Alankar RBSE Board Exam",
            "English Grammar Letter Writing Class 12 Flamingo",
            "JEE Advanced Rotational Motion Numericals",
        ] {
            let r = classify_with_cat(sample, "Education", &cats, 0);
            assert_eq!(r.kind, "study", "expected study for: {}", sample);
            assert!(!r.blocked, "expected allowed for: {}", sample);
        }
    }

    #[test]
    fn word_boundary_and_unicode_exactness() {
        let cats = all_cats();
        // "bio" DOES match standalone "bio".
        let r2 = classify("Complete bio notes pdf", &cats, 1200);
        assert_eq!(r2.kind, "hard");
        assert_eq!(r2.word, "bio");

        // Longest phrase wins at same start position.
        let r3 = classify("Biology class revision", &cats, 1200);
        assert_eq!(r3.kind, "hard");
        assert_eq!(r3.word, "biology class");

        // Case-insensitive & accented Unicode.
        let r4 = classify("Canción TRADUCCIÓN completa", &cats, 0);
        assert_eq!(r4.kind, "soft");
        assert_eq!(r4.word, "traducción");
        assert_eq!(r4.category, "songs");
        assert!(r4.blocked);
    }

    #[test]
    fn episode_regexes_always_blocked() {
        let none: Vec<String> = vec![];
        for sample in ["Breaking Show S01E04", "My Series s2 e12", "Drama Ep 7", "Drama Episode 105", "Show Season 3"] {
            let r = classify(sample, &none, 1200);
            assert_eq!(r.kind, "soft", "expected soft for {}", sample);
            assert_eq!(r.category, "movies", "expected movies for {}", sample);
            assert!(r.blocked);
        }
    }

    #[test]
    fn yt_category_blocks_non_study_always() {
        let none: Vec<String> = vec![];
        for cat in ["Music", "Gaming", "Comedy", "Entertainment", "Film & Animation", "Sports"] {
            let r = classify_with_cat("General Session", cat, &none, 1200);
            assert_eq!(r.kind, "soft", "expected blocked for YT cat {}", cat);
            assert!(r.blocked);
        }
    }
}
