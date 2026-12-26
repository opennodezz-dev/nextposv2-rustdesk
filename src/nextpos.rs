//! NextPOS remote support: settings built into this program.
//!
//! The ID server and its public key come from the build's environment
//! (NEXTPOS_ID_SERVER, NEXTPOS_SERVER_KEY, optionally NEXTPOS_RELAY_SERVER),
//! so they are not in the source. When set, they override anything stored on
//! the device or given on the command line, so the program only ever talks to
//! our servers.
//!
//! It also locks the program down to what a NextPOS station needs: it only
//! takes support sessions, never connects out, and has file transfer, the
//! clipboard, the update check, accounts and the settings screen switched off.
//! These can't be changed on the device. NextPOS still sets the access secret
//! from the command line.

use hbb_common::config;
use std::collections::HashMap;

const ID_SERVER: Option<&str> = option_env!("NEXTPOS_ID_SERVER");
const SERVER_KEY: Option<&str> = option_env!("NEXTPOS_SERVER_KEY");
const RELAY_SERVER: Option<&str> = option_env!("NEXTPOS_RELAY_SERVER");

fn non_empty(v: Option<&'static str>) -> Option<&'static str> {
    v.map(str::trim).filter(|s| !s.is_empty())
}

/// The built-in settings, as (option, value) pairs. Empty when the build had none.
pub fn build_settings() -> Vec<(&'static str, &'static str)> {
    let mut out = Vec::new();
    if let (Some(id), Some(key)) = (non_empty(ID_SERVER), non_empty(SERVER_KEY)) {
        out.push(("custom-rendezvous-server", id));
        out.push(("key", key));
        if let Some(relay) = non_empty(RELAY_SERVER) {
            out.push(("relay-server", relay));
        }
    }
    out
}

/// Features a station doesn't need, switched off for good (`Config` options).
pub const LOCKED_OPTIONS: &[(&str, &str)] = &[
    ("enable-file-transfer", "N"),
    ("enable-clipboard", "N"),
    ("enable-file-copy-paste", "N"),
    ("enable-audio", "N"),
    ("enable-camera", "N"),
    ("enable-terminal", "N"),
    ("enable-tunnel", "N"),
    ("enable-remote-printer", "N"),
    ("enable-remote-restart", "N"),
    ("enable-lan-discovery", "N"),
    ("direct-server", "N"),
    ("allow-remote-config-modification", "N"),
];

/// Stations: sessions open only with the access secret, and nobody at the station is
/// asked to accept. On Windows NextPOS sets the secret (the same as the station kit);
/// on Android the support app makes its own (`own_secret` below, NXTPOSV2-358). No
/// one-time password is ever shown.
#[cfg(any(windows, target_os = "android"))]
pub const SECRET_ONLY_OPTIONS: &[(&str, &str)] = &[
    ("verification-method", "use-permanent-password"),
    ("approve-mode", "password"),
];

/// This device's own settings (`LocalConfig` options): no update check or self-update,
/// no warning about phone scams (sessions come only through the portal), and no IPv6 or
/// WebRTC direct connections, so nothing asks outside STUN servers for our address.
pub const LOCKED_LOCAL_OPTIONS: &[(&str, &str)] = &[
    ("enable-check-update", "N"),
    ("allow-auto-update", "N"),
    ("show-scam-warning", "N"),
    ("enable-ipv6-punch", "N"),
    ("enable-webrtc", "N"),
];

/// Fixed for the program's life: incoming sessions only, no settings screen,
/// no address book or account sign-in, nothing listening for direct connections.
pub const HARD_OPTIONS: &[(&str, &str)] = &[
    ("conn-type", "incoming"),
    ("disable-settings", "Y"),
    ("disable-ab", "Y"),
    ("disable-account", "Y"),
    ("disable-tcp-listen", "Y"),
];

/// With the settings screen off, NextPOS still sets the access secret from the command line.
/// No calls to a RustDesk Pro account server (port 21114): we run the free servers only.
pub const BUILTIN_OPTIONS: &[(&str, &str)] = &[
    ("allow-command-line-settings-when-settings-disabled", "Y"),
    ("register-device", "N"),
    // Staff can't stop support on the tablet; the store switches it off through NextPOS.
    ("hide-stop-service", "Y"),
    // No tray icon on Windows: nothing on a till to click, open or quit.
    ("hide-tray", "Y"),
];

/// Windows stations have no RustDesk window: started with no arguments (a shortcut, a
/// double-click) or asked to connect out, the program just exits. The connection window
/// (`--cm`) still opens during a session, as it carries the "Support is connected" banner,
/// and the command-line switches NextPOS uses (`--silent-install`, `--password`,
/// `--get-id`) work as before.
pub fn station_opens_no_window(args: &[String], connects_out: bool) -> bool {
    is_station() && (args.is_empty() || connects_out)
}

/// True on a NextPOS station build (the settings screen is locked off for good).
pub fn is_station() -> bool {
    hbb_common::config::is_disable_settings()
}

/// Per-session permissions sent by the ID server (RustDesk Pro's "control permissions")
/// can switch features like file transfer back on. A station ignores them, so only its
/// own locked settings count, whatever a server sends.
pub fn station_permissions<T>(from_server: Option<T>) -> Option<T> {
    permissions_for(is_station(), from_server)
}

fn permissions_for<T>(station: bool, from_server: Option<T>) -> Option<T> {
    if station {
        None
    } else {
        from_server
    }
}

/// Whether this program answers a WebRTC offer that comes with a connection request.
/// RustDesk answers without reading `enable-webrtc` (see `handle_punch_hole`), so a
/// station's lock alone wouldn't stop a direct connection or a STUN lookup. A station
/// never answers; sessions go only through our relay (NXTPOSV2RS-86).
pub fn station_answers_webrtc() -> bool {
    answers_webrtc(is_station())
}

fn answers_webrtc(station: bool) -> bool {
    !(station && LOCKED_LOCAL_OPTIONS.contains(&("enable-webrtc", "N")))
}

/// Whether a connection request must go through our relay. On a station always: RustDesk would
/// otherwise punch a UDP or TCP hole for a client that asks for it (`udp_port`), and the session
/// would run directly, outside our relay (contract 0.129; NXTPOSV2RS-86, security review).
pub fn station_relay_only() -> bool {
    is_station()
}

/// Puts the built-in settings above everything else. Safe to call more than once.
pub fn apply_build_settings() {
    let settings = build_settings();
    let mut over = config::OVERWRITE_SETTINGS.write().unwrap();
    apply_to(&mut over, &settings);
    apply_to(&mut over, LOCKED_OPTIONS);
    #[cfg(any(windows, target_os = "android"))]
    apply_to(&mut over, SECRET_ONLY_OPTIONS);
    drop(over);
    apply_to(&mut config::OVERWRITE_LOCAL_SETTINGS.write().unwrap(), LOCKED_LOCAL_OPTIONS);
    apply_to(&mut config::HARD_SETTINGS.write().unwrap(), HARD_OPTIONS);
    apply_to(&mut config::BUILTIN_SETTINGS.write().unwrap(), BUILTIN_OPTIONS);
}

fn apply_to(over: &mut HashMap<String, String>, settings: &[(&str, &str)]) {
    for (k, v) in settings {
        over.insert((*k).to_owned(), (*v).to_owned());
    }
}

/// The Android support app's own access secret (NXTPOSV2-358, the draft section 8 text).
///
/// The app makes a random secret of 128 bits and gives RustDesk only that, so only
/// RustDesk's salted hash is ever on disk. The plain secret is kept in memory, for the
/// heartbeat to send (a later part); it's lost on a restart, so a restart always makes a
/// new one. A new one is also made when support is switched on, when any session ends,
/// and when the current one is 30 days old (checked every 5 minutes, never mid-session).
pub mod own_secret {
    use std::sync::Mutex;

    /// At least 128 bits, as the contract asks: 16 random bytes, written as 32 hex digits.
    pub const SECRET_BYTES: usize = 16;
    /// The longest a secret may stay in use.
    pub const MAX_AGE_SECS: u64 = 30 * 24 * 60 * 60;

    /// The plain secret and when it was made (Unix seconds). Memory only.
    static CURRENT: Mutex<Option<(String, u64)>> = Mutex::new(None);

    pub fn new_secret() -> String {
        use hbb_common::rand::RngCore;
        let mut bytes = [0u8; SECRET_BYTES];
        hbb_common::rand::rngs::OsRng.fill_bytes(&mut bytes);
        bytes.iter().map(|b| format!("{b:02x}")).collect()
    }

    /// A new secret is due when there is none in memory, or it's 30 days old, and no
    /// session is running.
    pub fn is_due(current_made: Option<u64>, now: u64, session_running: bool) -> bool {
        if session_running {
            return false;
        }
        match current_made {
            None => true,
            Some(made) => now.saturating_sub(made) >= MAX_AGE_SECS,
        }
    }

    fn now() -> u64 {
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_secs())
            .unwrap_or(0)
    }

    /// Make a new secret and hand it to RustDesk. The old one stops working at once.
    /// The lock is held throughout, so two renewals at once can't leave RustDesk with one
    /// secret and memory with another. On failure nothing is kept in memory, so the next
    /// check (at most `CHECK_EVERY_SECS` later) tries again.
    pub fn renew() -> bool {
        let mut current = CURRENT.lock().unwrap();
        let secret = new_secret();
        if !hbb_common::config::Config::set_permanent_password(&secret) {
            *current = None;
            hbb_common::log::error!("NextPOS: the new access secret was refused; retrying soon");
            return false;
        }
        // secret_made tells secrets apart (contract section 8), so it's always later than the last one.
        let made = next_made(LAST_MADE.load(std::sync::atomic::Ordering::SeqCst), now());
        LAST_MADE.store(made, std::sync::atomic::Ordering::SeqCst);
        *current = Some((secret, made));
        hbb_common::log::info!("NextPOS: a new access secret was made");
        true
    }

    static LAST_MADE: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);

    /// The new secret's time: now, or one second after the last one if that isn't earlier.
    pub fn next_made(last: u64, now: u64) -> u64 {
        if now > last {
            now
        } else {
            last + 1
        }
    }

    /// `secret_made` as the contract writes it: UTC, `YYYY-MM-DDTHH:MM:SSZ`.
    pub fn format_made(secs: u64) -> String {
        hbb_common::chrono::DateTime::<hbb_common::chrono::Utc>::from_timestamp(secs as i64, 0)
            .map(|d| d.format("%Y-%m-%dT%H:%M:%SZ").to_string())
            .unwrap_or_default()
    }

    /// The plain secret and its time, for the support app's own heartbeat only. Never logged.
    pub fn current() -> Option<(String, u64)> {
        CURRENT.lock().unwrap().clone()
    }

    /// How often the app checks whether a new secret is due (or a failed one needs retrying).
    pub const CHECK_EVERY_SECS: u64 = 5 * 60;

    /// Makes one if it's due (none yet, a failed renewal, or 30 days old) and no session runs.
    pub fn ensure(session_running: bool) {
        let made = CURRENT.lock().unwrap().as_ref().map(|(_, m)| *m);
        if is_due(made, now(), session_running) {
            renew();
        }
    }

    /// Support was switched on: always a new secret, unless a session is running (then it
    /// comes when that session ends).
    pub fn on_switched_on(session_running: bool) {
        if session_running {
            ensure(true);
        } else {
            renew();
        }
    }

    /// Called when any signed-in session has ended: the secret it used is replaced at once.
    /// Other sessions still running keep going; they're already signed in.
    pub fn on_session_ended() {
        renew();
    }

    /// Runs for the app's life: the 30-day replacement and retries after a failure.
    pub fn start_checks(session_count: fn() -> usize) {
        std::thread::spawn(move || loop {
            std::thread::sleep(std::time::Duration::from_secs(CHECK_EVERY_SECS));
            ensure(session_count() > 0);
        });
    }

    /// When the current secret was made, for the heartbeat's `secret_made`.
    pub fn made() -> Option<u64> {
        CURRENT.lock().unwrap().as_ref().map(|(_, m)| *m)
    }
}


/// The store owner's switch for remote support, given by the app in charge (contract section 8,
/// v0.117; NXTPOSV2-358). Kept in the support app's own settings, so RustDesk's own "start
/// service" (its screen, or a restart) can't switch support back on while the store has it off.
#[cfg(target_os = "android")]
pub mod switch {
    use hbb_common::config::Config;

    const KEY: &str = "nextpos-switched-off";

    /// Held while the switch changes and while RustDesk's own start checks it, so a start can't
    /// slip between the two and leave the station registered while it reads off.
    pub static LOCK: std::sync::Mutex<()> = std::sync::Mutex::new(());

    pub fn is_off() -> bool {
        Config::get_option(KEY) == "Y"
    }

    /// Off: no new sessions (RustDesk's own stopped state), every running session ends now, and a
    /// new secret, so one known before can't sign in later. Sign-in also checks the switch.
    /// On: only the flag clears; starting is RustDesk's own start, which also makes a new secret.
    /// The caller holds [LOCK].
    pub fn set_off_locked(off: bool) {
        if off {
            Config::set_option(KEY.into(), "Y".into());
            Config::set_option("stop-service".into(), "Y".into());
            crate::ui_cm_interface::close_all();
            super::own_secret::renew();
            crate::rendezvous_mediator::RendezvousMediator::restart();
        } else {
            Config::set_option(KEY.into(), "".into());
        }
    }

    /// RustDesk's own start (its "start service"), refused while off. The caller holds [LOCK].
    pub fn start_service_locked() {
        if super::is_station() && is_off() {
            hbb_common::log::warn!("NextPOS: support is switched off by the store; not starting");
            return;
        }
        Config::set_option("stop-service".into(), "".into());
        // Support switched on: a new access secret.
        if super::is_station() {
            super::own_secret::on_switched_on(crate::server::authed_session_count() > 0);
        }
        crate::rendezvous_mediator::reset_needs_deploy_notification();
        crate::rendezvous_mediator::RendezvousMediator::restart();
    }
}

/// Since when sessions have been running without a break, for "is a session running, and since
/// when" (contract section 8, v0.117). Memory only.
pub mod session_since {
    use std::sync::Mutex;

    static SINCE: Mutex<Option<u64>> = Mutex::new(None);

    /// The time to keep after the number of signed-in sessions changed to `count`.
    pub fn next(prev: Option<u64>, count: usize, now: u64) -> Option<u64> {
        if count == 0 {
            None
        } else {
            prev.or(Some(now))
        }
    }

    pub fn update(count: usize) {
        let now = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_secs())
            .unwrap_or(0);
        let mut since = SINCE.lock().unwrap();
        *since = next(*since, count, now);
    }

    pub fn get() -> Option<u64> {
        *SINCE.lock().unwrap()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    // These tests never touch the program's shared settings, so other tests
    // in the same run see the device's settings unchanged.

    #[test]
    fn stations_ignore_permissions_from_the_server() {
        assert_eq!(permissions_for(true, Some("file transfer on")), None);
        assert_eq!(permissions_for(false, Some("file transfer on")), Some("file transfer on"));
        assert_eq!(permissions_for::<&str>(false, None), None);
    }

    #[test]
    fn id_and_key_go_together() {
        let s = build_settings();
        let has_id = s.iter().any(|(k, _)| *k == "custom-rendezvous-server");
        let has_key = s.iter().any(|(k, _)| *k == "key");
        assert_eq!(has_id, has_key);
    }

    #[test]
    fn built_in_settings_replace_stored_ones() {
        let mut over = HashMap::new();
        over.insert("custom-rendezvous-server".to_owned(), "elsewhere.example".to_owned());
        over.insert("other-option".to_owned(), "kept".to_owned());
        let ours = [("custom-rendezvous-server", "ours.example:21116"), ("key", "abc=")];
        apply_to(&mut over, &ours);
        assert_eq!(over["custom-rendezvous-server"], "ours.example:21116");
        assert_eq!(over["key"], "abc=");
        assert_eq!(over["other-option"], "kept");
    }

    /// Contract section 8: file transfer, the clipboard and direct access are off on a station.
    /// Named here, not read from LOCKED_OPTIONS, so a line deleted there fails this test
    /// (NXTPOSV2RS-76, from Research's list on NXTPOSV2-540).
    const CONTRACT_OFF: &[&str] = &[
        "enable-file-transfer",
        "enable-file-copy-paste",
        "enable-clipboard",
        "direct-server",
        "enable-tunnel",
        "enable-terminal",
        "enable-remote-restart",
        "enable-lan-discovery",
        "allow-remote-config-modification",
    ];

    #[test]
    fn the_contracts_switched_off_features_are_locked_and_in_force() {
        for k in CONTRACT_OFF {
            assert!(LOCKED_OPTIONS.contains(&(*k, "N")), "{k} is not locked off");
        }
        // Applied the way apply_build_settings applies them, to a map of this test's own: changing
        // RustDesk's shared settings here would switch features off under other tests running alongside.
        let mut over = HashMap::new();
        over.insert("enable-file-transfer".to_owned(), "Y".to_owned()); // a setting someone turned on
        apply_to(&mut over, LOCKED_OPTIONS);
        for k in CONTRACT_OFF {
            let v = over.get(*k).map(String::as_str);
            assert_eq!(v, Some("N"), "{k} is not in force");
            assert!(!config::option2bool(k, v.unwrap()), "{k} still reads as on");
        }
        // Nothing listens for direct connections either.
        assert!(HARD_OPTIONS.contains(&("disable-tcp-listen", "Y")));
    }

    #[test]
    fn station_features_are_switched_off() {
        for (k, v) in LOCKED_OPTIONS {
            assert!(k.starts_with("enable-") || k.starts_with("allow-") || *k == "direct-server");
            assert!(!config::option2bool(k, v), "{k} would still be on");
        }
        for (k, v) in LOCKED_LOCAL_OPTIONS {
            assert!(!config::option2bool(k, v), "{k} would still be on");
        }
        assert!(HARD_OPTIONS.contains(&("conn-type", "incoming")));
        #[cfg(any(windows, target_os = "android"))]
        assert!(SECRET_ONLY_OPTIONS.contains(&("verification-method", "use-permanent-password")));
        assert!(BUILTIN_OPTIONS
            .contains(&("allow-command-line-settings-when-settings-disabled", "Y")));
        assert!(BUILTIN_OPTIONS.contains(&("register-device", "N")));
        assert!(BUILTIN_OPTIONS.contains(&("hide-stop-service", "Y")));
        assert!(BUILTIN_OPTIONS.contains(&("hide-tray", "Y")));
        assert!(LOCKED_LOCAL_OPTIONS.contains(&("show-scam-warning", "N")));
        assert!(LOCKED_LOCAL_OPTIONS.contains(&("enable-ipv6-punch", "N")));
        assert!(LOCKED_LOCAL_OPTIONS.contains(&("enable-webrtc", "N")));
        assert!(LOCKED_OPTIONS.contains(&("enable-lan-discovery", "N")));
    }

    #[test]
    fn own_secrets_are_128_bits_and_new_each_time() {
        let a = own_secret::new_secret();
        let b = own_secret::new_secret();
        assert_eq!(a.len(), 32);
        assert!(a.chars().all(|c| c.is_ascii_hexdigit() && !c.is_ascii_uppercase()));
        assert_ne!(a, b);
    }

    #[test]
    fn own_secret_is_replaced_when_due_but_never_during_a_session() {
        let day = 24 * 60 * 60;
        // None yet (first start, or after a restart): due.
        assert!(own_secret::is_due(None, 1_000, false));
        // Fresh: not due; 29 days: not due; 30 days: due.
        assert!(!own_secret::is_due(Some(1_000), 1_000, false));
        assert!(!own_secret::is_due(Some(0), 29 * day, false));
        assert!(own_secret::is_due(Some(0), 30 * day, false));
        // Never while a session is running, however old.
        assert!(!own_secret::is_due(None, 1_000, true));
        assert!(!own_secret::is_due(Some(0), 90 * day, true));
        // A clock that went back doesn't make it due.
        assert!(!own_secret::is_due(Some(5_000), 1_000, false));
    }

    #[test]
    fn secret_made_always_moves_forward_and_reads_as_the_contract_says() {
        assert_eq!(own_secret::next_made(0, 100), 100);
        assert_eq!(own_secret::next_made(100, 100), 101);
        assert_eq!(own_secret::next_made(105, 100), 106);
        assert_eq!(own_secret::format_made(0), "1970-01-01T00:00:00Z");
        assert_eq!(own_secret::format_made(1_798_000_000), "2026-12-23T04:26:40Z");
    }

    #[test]
    fn empty_values_are_ignored() {
        assert_eq!(non_empty(Some("  ")), None);
        assert_eq!(non_empty(None), None);
        assert_eq!(non_empty(Some(" a ")), Some("a"));
    }

    #[test]
    fn session_since_starts_with_the_first_and_clears_when_none_are_left() {
        use super::session_since::next;
        assert_eq!(next(None, 1, 100), Some(100));
        assert_eq!(next(Some(100), 2, 200), Some(100));
        assert_eq!(next(Some(100), 1, 300), Some(100));
        assert_eq!(next(Some(100), 0, 400), None);
        assert_eq!(next(None, 0, 500), None);
    }

    #[test]
    fn a_station_never_answers_a_webrtc_offer() {
        assert!(!answers_webrtc(true));
        assert!(answers_webrtc(false));
    }

    #[test]
    fn the_connection_request_asks_before_answering_webrtc() {
        // The refusal only counts if handle_punch_hole asks: without that line, a station
        // answers any offer whatever the lock says (NXTPOSV2RS-86).
        // Comments don't count, and the check must be a plain `&&`: not negated, not or-ed.
        let src: String = include_str!("rendezvous_mediator.rs")
            .lines()
            .filter(|l| !l.trim_start().starts_with("//"))
            .collect::<Vec<_>>()
            .join("\n");
        let at = src.find("let webrtc_viable = ").expect("handle_punch_hole decides webrtc_viable");
        let rule = &src[at..at + src[at..].find(';').unwrap()];
        assert!(rule.contains("&& crate::nextpos::station_answers_webrtc()"), "{rule}");
        assert!(!rule.contains("!crate::nextpos::station_answers_webrtc"), "{rule}");
        // No `||` at the top level, where it could bypass the check; RustDesk's own `(a || b)` inside brackets is fine.
        let mut depth = 0i32;
        let top: String = rule
            .chars()
            .filter(|c| {
                match *c {
                    '(' => depth += 1,
                    ')' => depth -= 1,
                    _ => {}
                }
                depth == 0
            })
            .collect();
        assert!(!top.contains("||"), "{rule}");
        assert!(src.contains("let webrtc_sdp_answer = if webrtc_viable {"), "the answer is gated by it");
    }

    #[test]
    fn every_connection_request_on_a_station_goes_through_our_relay() {
        // Both places that decide between a direct connection and our relay ask (NXTPOSV2RS-86).
        let src: String = include_str!("rendezvous_mediator.rs")
            .lines()
            .filter(|l| !l.trim_start().starts_with("//"))
            .collect::<Vec<_>>()
            .join("\n");
        let relays: Vec<&str> = src.match_indices("let relay = ").map(|(i, _)| &src[i..i + src[i..].find(';').unwrap()]).collect();
        assert_eq!(relays.len(), 2, "{relays:?}");
        for r in relays {
            assert!(r.ends_with("|| crate::nextpos::station_relay_only()"), "{r}");
        }
    }
}
