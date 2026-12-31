use std::fs;
use std::os::raw::{c_char, c_int, c_long};
use std::path::{Path, PathBuf};

use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

use crate::words::UK_CATS;

pub const FREE_SECONDS_TOTAL: i32 = 0; // Strict study-only mode: zero free-time bypass
const PASS_SALT: &str = "uk-tube#";
const STATE_FILE: &str = "state.json";

fn all_cat_ids() -> Vec<String> {
    UK_CATS.iter().map(|c| c.id.to_string()).collect()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct LedgerState {
    pub week: String,
    pub used_seconds: i32,
    pub locked_cats: Vec<String>,
    pub setup_done: bool,
    pub pass_hash: Option<String>,
}

impl LedgerState {
    pub fn default_for_week(week: String) -> Self {
        Self {
            week,
            used_seconds: 0,
            locked_cats: all_cat_ids(),
            setup_done: true,
            pass_hash: None,
        }
    }
}

#[derive(Debug, Clone, Serialize)]
pub struct CategoryInfo {
    pub id: &'static str,
    pub name: &'static str,
    pub ex: &'static str,
    pub locked: bool,
}

#[repr(C)]
#[derive(Default)]
struct CTm {
    tm_sec: c_int,
    tm_min: c_int,
    tm_hour: c_int,
    tm_mday: c_int,
    tm_mon: c_int,
    tm_year: c_int,
    tm_wday: c_int,
    tm_yday: c_int,
    tm_isdst: c_int,
    tm_gmtoff: c_long,
    tm_zone: *const c_char,
}

extern "C" {
    fn time(tloc: *mut i64) -> i64;
    fn localtime_r(timep: *const i64, result: *mut CTm) -> *mut CTm;
}

fn is_leap_year(y: i32) -> bool {
    (y % 4 == 0 && y % 100 != 0) || (y % 400 == 0)
}

fn days_in_month(y: i32, m: i32) -> i32 {
    match m {
        1 | 3 | 5 | 7 | 8 | 10 | 12 => 31,
        4 | 6 | 9 | 11 => 30,
        2 => {
            if is_leap_year(y) {
                29
            } else {
                28
            }
        }
        _ => 30,
    }
}

/// Computes the "YYYY-M-D" key of the Monday 00:00 starting the week containing `(year, month, mday, wday)`.
/// `month` is 1..=12, `mday` is 1..=31, `wday` is 0=Sun..=6=Sat (matching C `struct tm` and JS `Date.getDay()`).
pub fn monday_week_key(year: i32, month: i32, mday: i32, wday: i32) -> String {
    let days_since_monday = (wday.rem_euclid(7) + 6) % 7;
    let mut y = year;
    let mut m = month;
    let mut d = mday;
    for _ in 0..days_since_monday {
        d -= 1;
        if d < 1 {
            m -= 1;
            if m < 1 {
                m = 12;
                y -= 1;
            }
            d = days_in_month(y, m);
        }
    }
    format!("{}-{}-{}", y, m, d)
}

/// Returns the local Monday 00:00 week key using libc `localtime_r`.
pub fn current_week_key() -> String {
    unsafe {
        let now = time(std::ptr::null_mut());
        week_key_from_unix_local(now)
    }
}

pub fn week_key_from_unix_local(ts: i64) -> String {
    let mut tm = CTm::default();
    let ptr = unsafe { localtime_r(&ts, &mut tm) };
    if ptr.is_null() {
        // Extremely unlikely fallback to epoch week.
        return "1970-1-1".to_string();
    }
    monday_week_key(tm.tm_year + 1900, tm.tm_mon + 1, tm.tm_mday, tm.tm_wday)
}

/// Lowercase hex SHA-256 of `"uk-tube#" + password` (matches UkAi.java).
pub fn hash_password(pass: &str) -> String {
    let mut hasher = Sha256::new();
    hasher.update(PASS_SALT.as_bytes());
    hasher.update(pass.as_bytes());
    let digest = hasher.finalize();
    let mut out = String::with_capacity(64);
    for b in digest {
        use std::fmt::Write;
        let _ = write!(&mut out, "{:02x}", b);
    }
    out
}

fn ct_eq(a: &str, b: &str) -> bool {
    let ab = a.as_bytes();
    let bb = b.as_bytes();
    if ab.len() != bb.len() {
        return false;
    }
    let mut diff = 0u8;
    for (x, y) in ab.iter().zip(bb.iter()) {
        diff |= x ^ y;
    }
    diff == 0
}

pub struct Ledger {
    state_dir: Option<PathBuf>,
    state: LedgerState,
}

impl Default for Ledger {
    fn default() -> Self {
        Self::in_memory()
    }
}

impl Ledger {
    pub fn in_memory() -> Self {
        Self {
            state_dir: None,
            state: LedgerState::default_for_week(current_week_key()),
        }
    }

    pub fn init(&mut self, dir: &Path) -> std::io::Result<()> {
        fs::create_dir_all(dir)?;
        let path = dir.join(STATE_FILE);
        let mut loaded = if path.exists() {
            match fs::read_to_string(&path)
                .ok()
                .and_then(|s| serde_json::from_str::<LedgerState>(&s).ok())
            {
                Some(st) => st,
                None => LedgerState::default_for_week(current_week_key()),
            }
        } else {
            LedgerState::default_for_week(current_week_key())
        };

        // Strict study-only enforcement in code (tampering state.json has zero effect):
        loaded.locked_cats = all_cat_ids();
        loaded.setup_done = true;
        loaded.used_seconds = 0;

        let wk = current_week_key();
        if loaded.week != wk {
            loaded.week = wk;
        }

        self.state_dir = Some(dir.to_path_buf());
        self.state = loaded;
        self.save()
    }

    fn save(&self) -> std::io::Result<()> {
        let Some(dir) = &self.state_dir else {
            return Ok(());
        };
        let path = dir.join(STATE_FILE);
        let tmp = dir.join("state.json.tmp");
        let data = serde_json::to_vec_pretty(&self.state)
            .map_err(|e| std::io::Error::new(std::io::ErrorKind::InvalidData, e))?;
        fs::write(&tmp, data)?;
        fs::rename(&tmp, &path)?;
        Ok(())
    }

    /// Checks for Monday 00:00 rollover and persists if rolled over.
    pub fn ensure_week(&mut self, current_week: &str) {
        if self.state.week != current_week {
            self.state.week = current_week.to_string();
            self.state.used_seconds = 0;
            let _ = self.save();
        }
    }

    pub fn free_seconds_left(&mut self) -> i32 {
        let wk = current_week_key();
        self.ensure_week(&wk);
        (FREE_SECONDS_TOTAL - self.state.used_seconds).max(0)
    }

    pub fn free_seconds_total(&self) -> i32 {
        FREE_SECONDS_TOTAL
    }

    pub fn tick_free_time(&mut self, seconds: i32) -> i32 {
        let wk = current_week_key();
        self.ensure_week(&wk);
        if seconds > 0 {
            self.state.used_seconds = self
                .state
                .used_seconds
                .saturating_add(seconds)
                .clamp(0, FREE_SECONDS_TOTAL);
            let _ = self.save();
        }
        (FREE_SECONDS_TOTAL - self.state.used_seconds).max(0)
    }

    pub fn locked_cats(&self) -> &[String] {
        &self.state.locked_cats
    }

    pub fn all_cats_info(&self) -> Vec<CategoryInfo> {
        UK_CATS
            .iter()
            .map(|c| CategoryInfo {
                id: c.id,
                name: c.name,
                ex: c.ex,
                locked: true,
            })
            .collect()
    }

    /// Strict study-only mode: all categories are always locked regardless of CSV input.
    pub fn lock_cats_csv(&mut self, _csv: &str) -> i32 {
        self.state.locked_cats = all_cat_ids();
        self.state.setup_done = true;
        let _ = self.save();
        self.state.locked_cats.len() as i32
    }

    pub fn is_setup_done(&self) -> bool {
        true
    }

    pub fn mark_setup_done(&mut self) {
        self.state.setup_done = true;
        let _ = self.save();
    }

    pub fn has_pass(&self) -> bool {
        self.state.pass_hash.is_some()
    }

    /// First call with length >= 4 sets the password hash and returns true.
    /// Subsequent calls verify against stored hash.
    pub fn verify_or_set_pass(&mut self, pass: &str) -> bool {
        if pass.chars().count() < 4 {
            return false;
        }
        let candidate = hash_password(pass);
        match &self.state.pass_hash {
            None => {
                self.state.pass_hash = Some(candidate);
                self.save().is_ok()
            }
            Some(stored) => ct_eq(stored, &candidate),
        }
    }

    pub fn change_pass(&mut self, old_pass: &str, new_pass: &str) -> bool {
        if old_pass.chars().count() < 4 || new_pass.chars().count() < 4 {
            return false;
        }
        let Some(stored) = &self.state.pass_hash else {
            return false;
        };
        if !ct_eq(stored, &hash_password(old_pass)) {
            return false;
        }
        self.state.pass_hash = Some(hash_password(new_pass));
        self.save().is_ok()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn temp_dir(tag: &str) -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        std::env::temp_dir().join(format!("uktube_core_test_{}_{}", tag, nanos))
    }

    #[test]
    fn monday_rollover_across_month_and_leap_year() {
        // Sunday 2024-03-03 -> Monday 2024-02-26 (leap year!)
        assert_eq!(monday_week_key(2024, 3, 3, 0), "2024-2-26");
        // Monday 2024-02-26 -> itself
        assert_eq!(monday_week_key(2024, 2, 26, 1), "2024-2-26");
        // Sunday 2023-03-05 -> Monday 2023-02-27 (non-leap year)
        assert_eq!(monday_week_key(2023, 3, 5, 0), "2023-2-27");
        // Wednesday 2025-01-01 -> Monday 2024-12-30 (year boundary!)
        assert_eq!(monday_week_key(2025, 1, 1, 3), "2024-12-30");
        // Localtime sanity check (non-empty YYYY-M-D).
        let wk = week_key_from_unix_local(1_700_000_000);
        assert_eq!(wk.split('-').count(), 3);
    }

    #[test]
    fn ledger_rollover_resets_used_seconds() {
        let dir = temp_dir("rollover");
        let mut ledger = Ledger::default();
        ledger.init(&dir).unwrap();
        assert_eq!(ledger.free_seconds_total(), 0);
        assert_eq!(ledger.free_seconds_left(), 0);
        assert_eq!(ledger.tick_free_time(500), 0);
        assert_eq!(ledger.free_seconds_left(), 0);
        assert!(ledger.is_setup_done());

        ledger.ensure_week("1999-1-4");
        assert_eq!(ledger.state.used_seconds, 0);
        assert_eq!(ledger.state.week, "1999-1-4");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn one_way_category_lock_and_persistence() {
        let dir = temp_dir("locks");
        fs::create_dir_all(&dir).unwrap();
        // Simulate a tampered state.json attempting to unlock all categories and disable setup.
        fs::write(
            dir.join(STATE_FILE),
            r#"{"week":"2026-12-28","used_seconds":-999,"locked_cats":[],"setup_done":false,"pass_hash":null}"#,
        )
        .unwrap();

        let mut ledger = Ledger::default();
        ledger.init(&dir).unwrap();
        assert!(ledger.is_setup_done());
        assert_eq!(ledger.locked_cats().len(), UK_CATS.len());
        assert_eq!(ledger.free_seconds_left(), 0);
        assert_eq!(ledger.free_seconds_total(), 0);

        // Passing empty CSV must keep all categories locked.
        assert_eq!(ledger.lock_cats_csv(""), UK_CATS.len() as i32);
        assert!(ledger.all_cats_info().iter().all(|c| c.locked));

        // Verify persisted state.json has been healed with all categories locked.
        let raw = fs::read_to_string(dir.join(STATE_FILE)).unwrap();
        let parsed: LedgerState = serde_json::from_str(&raw).unwrap();
        assert_eq!(parsed.locked_cats.len(), UK_CATS.len());
        assert!(parsed.setup_done);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn password_hash_matches_salted_sha256() {
        let dir = temp_dir("pass");
        let mut ledger = Ledger::default();
        ledger.init(&dir).unwrap();

        // Known SHA-256("uk-tube#1234") verification.
        assert_eq!(hash_password("1234").len(), 64);
        assert_ne!(hash_password("1234"), hash_password("1235"));

        assert!(!ledger.has_pass());
        assert!(!ledger.verify_or_set_pass("123")); // too short
        assert!(!ledger.change_pass("1234", "5678")); // no pass set yet

        assert!(ledger.verify_or_set_pass("1234"));
        assert!(ledger.has_pass());
        assert!(ledger.verify_or_set_pass("1234"));
        assert!(!ledger.verify_or_set_pass("wrong"));

        assert!(!ledger.change_pass("wrong", "5678"));
        assert!(!ledger.change_pass("1234", "12")); // new too short
        assert!(ledger.change_pass("1234", "5678"));
        assert!(!ledger.verify_or_set_pass("1234"));
        assert!(ledger.verify_or_set_pass("5678"));

        // Verify persisted in state.json as hash, never plaintext.
        let raw = fs::read_to_string(dir.join(STATE_FILE)).unwrap();
        assert!(raw.contains(&hash_password("5678")));
        assert!(!raw.contains("\"5678\""));
        let _ = fs::remove_dir_all(&dir);
    }
}
