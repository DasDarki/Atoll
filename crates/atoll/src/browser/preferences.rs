use std::path::PathBuf;

use atoll_i18n::Language;
use atoll_storage::Storage;
use atoll_storage::prelude::*;

const DEFAULT_FROZEN_LIMIT: usize = 6;
const DEFAULT_DEV_TOOLS_SIZE: u32 = 320;
const DEFAULT_ARCHIVE_SUGGESTION_WEEKS: u32 = 4;
pub const MAX_FROZEN_LIMIT: usize = 20;
pub const MAX_ARCHIVE_SUGGESTION_WEEKS: u32 = 52;
pub const MAX_ARCHIVE_TABS_AFTER_DAYS: u32 = 365;
const DEFAULT_MEMORY_LIMIT_GB: u32 = 4;
const DEFAULT_HIDE_SHORTCUT: &str = "Alt+L";
const DEFAULT_SYNC_SERVER: &str = "https://atoll.dasdarki.de";
pub const MAX_MEMORY_LIMIT_GB: u32 = 64;

/// What Atoll does when a page is not there any more.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub enum ArchiveFallback {
    /// Nothing, and the archive is never asked.
    Off,
    /// Asks whether the copy of the Internet Archive should be opened.
    #[default]
    Ask,
    /// Opens the copy right away.
    Automatic,
}

impl ArchiveFallback {
    fn parse(text: &str) -> Option<Self> {
        match text {
            "off" => Some(ArchiveFallback::Off),
            "ask" => Some(ArchiveFallback::Ask),
            "automatic" => Some(ArchiveFallback::Automatic),
            _ => None,
        }
    }

    fn as_str(self) -> &'static str {
        match self {
            ArchiveFallback::Off => "off",
            ArchiveFallback::Ask => "ask",
            ArchiveFallback::Automatic => "automatic",
        }
    }
}

/// A search provider offered in the settings.
pub struct SearchEngine {
    pub name: &'static str,
    pub url: &'static str,
}

pub const SEARCH_ENGINES: &[SearchEngine] = &[
    SearchEngine {
        name: "Google",
        url: "https://www.google.com/search?q={query}",
    },
    SearchEngine {
        name: "DuckDuckGo",
        url: "https://duckduckgo.com/?q={query}",
    },
    SearchEngine {
        name: "Bing",
        url: "https://www.bing.com/search?q={query}",
    },
    SearchEngine {
        name: "Startpage",
        url: "https://www.startpage.com/do/search?q={query}",
    },
    SearchEngine {
        name: "Ecosia",
        url: "https://www.ecosia.org/search?q={query}",
    },
    SearchEngine {
        name: "Brave Search",
        url: "https://search.brave.com/search?q={query}",
    },
];

/// Every preference the user can change, stored in the settings table.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Preferences {
    /// Search address with a `{query}` placeholder.
    pub search_url: String,
    /// How many recently used tabs keep their engine instance in the background.
    pub frozen_limit: usize,
    /// The page opened by the home button, empty for the Atoll start page.
    pub start_page: String,
    /// Whether new tabs load the start page instead of showing the Atoll start page.
    pub new_tab_start_page: bool,
    /// Whether a window starts on the Atoll start page, the remembered tab selected but not
    /// loaded until the user goes back to it.
    pub start_covered: bool,
    pub home_button: bool,
    pub sidebar_visible: bool,
    pub bookmarks_bar_visible: bool,
    /// Hides the bookmarks bar while it has no entries.
    pub bookmarks_bar_auto_hide: bool,
    /// Where downloads are saved, `None` for the system download directory.
    pub download_directory: Option<PathBuf>,
    /// Asks for a location before every download.
    pub download_ask: bool,
    /// Opens the download list when a download starts.
    pub download_panel: bool,
    /// Docks the developer tools to the right of the page instead of below it.
    pub dev_tools_docked_right: bool,
    /// Height, or width when docked right, of the developer tools in logical pixels.
    pub dev_tools_size: u32,
    /// Whether the browser goes through the VPN of the user.
    pub vpn_enabled: bool,
    /// How the browser gets out: `socks5`, `http`, `https` or `wireguard`.
    pub vpn_kind: String,
    /// The WireGuard configuration of the service, as a file on disk.
    pub vpn_config_path: Option<PathBuf>,
    pub vpn_host: String,
    pub vpn_port: u32,
    pub vpn_user: String,
    /// Kept in the profile as it is, like the proxy settings of any browser.
    pub vpn_password: String,
    /// How torrents get out: `vpn` through Atoll's own, `device` through one of the system.
    pub torrent_route: String,
    /// The network device torrents are tied to, while they go that way.
    pub torrent_device: String,
    /// Whether Atoll gives pieces back to the swarm while a torrent loads.
    pub torrent_upload: bool,
    /// What happens with a torrent file that was downloaded: `ask`, `load` or `keep`.
    pub torrent_files: String,
    /// Whether Atoll fills a login by itself when the site has exactly one in 1Password. Off,
    /// because every page with a login form would otherwise ask 1Password for permission.
    pub password_autofill: bool,
    /// Whether Atoll looks at GitHub now and then whether a newer version was released.
    pub update_check: bool,
    /// Whether the search over the pages of a workspace looks inside them as well.
    pub search_in_pages: bool,
    /// Whether Atoll remembers what the open pages show, so they can be searched.
    pub page_text_enabled: bool,
    /// Whether what the user typed into a field counts as part of a page.
    pub page_text_fields: bool,
    /// Whether what stands in an editor inside a page counts as part of it.
    pub page_text_drafts: bool,
    /// Hides the cookie banners the filter list knows.
    pub cookie_banners_hide: bool,
    /// Answers the cookie banners Atoll recognises with a refusal.
    pub cookie_banners_answer: bool,
    /// Islands unused for this many weeks are suggested for the archive, `0` suggests none.
    pub archive_suggestion_weeks: u32,
    /// Tabs not visited for this many days go to the archive on their own, `0` keeps them all.
    pub archive_tabs_after_days: u32,
    /// Puts background tabs to sleep while the pages use more memory than the budget.
    pub memory_limit_enabled: bool,
    /// The memory budget of all pages in binary gigabytes.
    pub memory_limit_gb: u32,
    /// The language of the user interface, `None` to follow the system.
    pub language: Option<Language>,
    /// What happens when a page cannot be reached any more.
    pub archive_fallback: ArchiveFallback,
    /// Whether a page that answers "not there" counts as gone too.
    pub archive_on_missing: bool,
    /// The keys that hide Atoll behind black and bring it back, written like `Alt+L`.
    pub hide_shortcut: String,
    /// The address of the Atoll Sync server.
    pub sync_server: String,
    /// How this device keeps in step, as [`atoll_sync_client::Mode::as_str`] names it.
    pub sync_mode: String,
    /// The name the other devices see, empty for the name of the computer.
    pub sync_device_name: String,
}

/// A single preference, used to store exactly what changed.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PreferenceKey {
    SearchUrl,
    FrozenLimit,
    StartPage,
    NewTabStartPage,
    StartCovered,
    HomeButton,
    SidebarVisible,
    BookmarksBarVisible,
    BookmarksBarAutoHide,
    DownloadDirectory,
    DownloadAsk,
    DownloadPanel,
    DevToolsDockedRight,
    DevToolsSize,
    ArchiveSuggestionWeeks,
    ArchiveTabsAfterDays,
    MemoryLimitEnabled,
    MemoryLimitGb,
    Language,
    ArchiveFallback,
    ArchiveOnMissing,
    HideShortcut,
    SyncServer,
    SyncMode,
    SyncDeviceName,
    CookieBannersHide,
    CookieBannersAnswer,
    VpnEnabled,
    VpnKind,
    VpnConfigPath,
    VpnHost,
    VpnPort,
    VpnUser,
    VpnPassword,
    TorrentRoute,
    TorrentDevice,
    TorrentUpload,
    TorrentFiles,
    PasswordAutofill,
    UpdateCheck,
    SearchInPages,
    PageTextEnabled,
    PageTextFields,
    PageTextDrafts,
}

impl PreferenceKey {
    fn storage_key(self) -> &'static str {
        match self {
            PreferenceKey::SearchUrl => "search_url",
            PreferenceKey::FrozenLimit => "frozen_limit",
            PreferenceKey::StartPage => "start_page",
            PreferenceKey::NewTabStartPage => "new_tab_start_page",
            PreferenceKey::StartCovered => "start_covered",
            PreferenceKey::HomeButton => "home_button",
            PreferenceKey::SidebarVisible => "sidebar_visible",
            PreferenceKey::BookmarksBarVisible => "bookmarks_bar_visible",
            PreferenceKey::BookmarksBarAutoHide => "bookmarks_bar_auto_hide",
            PreferenceKey::DownloadDirectory => "download_directory",
            PreferenceKey::DownloadAsk => "download_ask",
            PreferenceKey::DownloadPanel => "download_panel",
            PreferenceKey::DevToolsDockedRight => "dev_tools_docked_right",
            PreferenceKey::DevToolsSize => "dev_tools_size",
            PreferenceKey::ArchiveSuggestionWeeks => "archive_suggestion_weeks",
            PreferenceKey::ArchiveTabsAfterDays => "archive_tabs_after_days",
            PreferenceKey::MemoryLimitEnabled => "memory_limit_enabled",
            PreferenceKey::MemoryLimitGb => "memory_limit_gb",
            PreferenceKey::Language => "language",
            PreferenceKey::ArchiveFallback => "archive_fallback",
            PreferenceKey::ArchiveOnMissing => "archive_on_missing",
            PreferenceKey::HideShortcut => "hide_shortcut",
            PreferenceKey::SyncServer => "sync_server",
            PreferenceKey::SyncMode => "sync_mode",
            PreferenceKey::SyncDeviceName => "sync_device_name",
            PreferenceKey::CookieBannersHide => "cookie_banners_hide",
            PreferenceKey::CookieBannersAnswer => "cookie_banners_answer",
            PreferenceKey::VpnEnabled => "vpn_enabled",
            PreferenceKey::VpnKind => "vpn_kind",
            PreferenceKey::VpnConfigPath => "vpn_config_path",
            PreferenceKey::VpnHost => "vpn_host",
            PreferenceKey::VpnPort => "vpn_port",
            PreferenceKey::VpnUser => "vpn_user",
            PreferenceKey::VpnPassword => "vpn_password",
            PreferenceKey::TorrentRoute => "torrent_route",
            PreferenceKey::TorrentDevice => "torrent_device",
            PreferenceKey::TorrentUpload => "torrent_upload",
            PreferenceKey::TorrentFiles => "torrent_files",
            PreferenceKey::PasswordAutofill => "password_autofill",
            PreferenceKey::UpdateCheck => "update_check",
            PreferenceKey::SearchInPages => "search_in_pages",
            PreferenceKey::PageTextEnabled => "page_text_enabled",
            PreferenceKey::PageTextFields => "page_text_fields",
            PreferenceKey::PageTextDrafts => "page_text_drafts",
        }
    }
}

impl Default for Preferences {
    fn default() -> Self {
        Self {
            search_url: SEARCH_ENGINES[0].url.to_owned(),
            frozen_limit: DEFAULT_FROZEN_LIMIT,
            start_page: String::new(),
            new_tab_start_page: false,
            start_covered: false,
            home_button: false,
            sidebar_visible: true,
            bookmarks_bar_visible: true,
            bookmarks_bar_auto_hide: false,
            download_directory: None,
            download_ask: false,
            download_panel: true,
            dev_tools_docked_right: false,
            dev_tools_size: DEFAULT_DEV_TOOLS_SIZE,
            cookie_banners_hide: true,
            cookie_banners_answer: true,
            vpn_enabled: false,
            vpn_kind: "socks5".to_owned(),
            vpn_config_path: None,
            vpn_host: String::new(),
            vpn_port: 1080,
            vpn_user: String::new(),
            vpn_password: String::new(),
            torrent_route: "vpn".to_owned(),
            torrent_device: String::new(),
            torrent_upload: true,
            torrent_files: "ask".to_owned(),
            password_autofill: false,
            update_check: true,
            search_in_pages: false,
            page_text_enabled: true,
            page_text_fields: true,
            page_text_drafts: true,
            archive_suggestion_weeks: DEFAULT_ARCHIVE_SUGGESTION_WEEKS,
            archive_tabs_after_days: 0,
            memory_limit_enabled: true,
            memory_limit_gb: DEFAULT_MEMORY_LIMIT_GB,
            language: None,
            archive_fallback: ArchiveFallback::default(),
            archive_on_missing: false,
            hide_shortcut: DEFAULT_HIDE_SHORTCUT.to_owned(),
            sync_server: DEFAULT_SYNC_SERVER.to_owned(),
            sync_mode: atoll_sync_client::Mode::ReadWrite.as_str().to_owned(),
            sync_device_name: String::new(),
        }
    }
}

impl Preferences {
    pub fn load(storage: &Storage) -> Self {
        let defaults = Self::default();
        let text = |key: PreferenceKey| storage.setting(key.storage_key()).ok().flatten();
        let flag =
            |key: PreferenceKey, default: bool| text(key).map_or(default, |value| value == "true");
        Self {
            search_url: text(PreferenceKey::SearchUrl)
                .filter(|url| url.contains("{query}"))
                .unwrap_or(defaults.search_url),
            frozen_limit: text(PreferenceKey::FrozenLimit)
                .and_then(|limit| limit.parse::<usize>().ok())
                .map_or(defaults.frozen_limit, |limit| limit.min(MAX_FROZEN_LIMIT)),
            start_page: text(PreferenceKey::StartPage).unwrap_or_default(),
            new_tab_start_page: flag(PreferenceKey::NewTabStartPage, defaults.new_tab_start_page),
            start_covered: flag(PreferenceKey::StartCovered, defaults.start_covered),
            home_button: flag(PreferenceKey::HomeButton, defaults.home_button),
            sidebar_visible: flag(PreferenceKey::SidebarVisible, defaults.sidebar_visible),
            bookmarks_bar_visible: flag(
                PreferenceKey::BookmarksBarVisible,
                defaults.bookmarks_bar_visible,
            ),
            bookmarks_bar_auto_hide: flag(
                PreferenceKey::BookmarksBarAutoHide,
                defaults.bookmarks_bar_auto_hide,
            ),
            download_directory: text(PreferenceKey::DownloadDirectory)
                .filter(|path| !path.is_empty())
                .map(PathBuf::from),
            download_ask: flag(PreferenceKey::DownloadAsk, defaults.download_ask),
            download_panel: flag(PreferenceKey::DownloadPanel, defaults.download_panel),
            dev_tools_docked_right: flag(
                PreferenceKey::DevToolsDockedRight,
                defaults.dev_tools_docked_right,
            ),
            dev_tools_size: text(PreferenceKey::DevToolsSize)
                .and_then(|size| size.parse().ok())
                .unwrap_or(defaults.dev_tools_size),
            cookie_banners_hide: flag(
                PreferenceKey::CookieBannersHide,
                defaults.cookie_banners_hide,
            ),
            cookie_banners_answer: flag(
                PreferenceKey::CookieBannersAnswer,
                defaults.cookie_banners_answer,
            ),
            vpn_enabled: flag(PreferenceKey::VpnEnabled, defaults.vpn_enabled),
            vpn_kind: text(PreferenceKey::VpnKind).unwrap_or(defaults.vpn_kind),
            vpn_config_path: text(PreferenceKey::VpnConfigPath)
                .filter(|path| !path.is_empty())
                .map(PathBuf::from),
            vpn_host: text(PreferenceKey::VpnHost).unwrap_or(defaults.vpn_host),
            vpn_port: text(PreferenceKey::VpnPort)
                .and_then(|port| port.parse().ok())
                .filter(|port| *port > 0 && *port <= u32::from(u16::MAX))
                .unwrap_or(defaults.vpn_port),
            vpn_user: text(PreferenceKey::VpnUser).unwrap_or(defaults.vpn_user),
            vpn_password: text(PreferenceKey::VpnPassword).unwrap_or(defaults.vpn_password),
            torrent_route: text(PreferenceKey::TorrentRoute).unwrap_or(defaults.torrent_route),
            torrent_device: text(PreferenceKey::TorrentDevice).unwrap_or(defaults.torrent_device),
            torrent_upload: flag(PreferenceKey::TorrentUpload, defaults.torrent_upload),
            torrent_files: text(PreferenceKey::TorrentFiles).unwrap_or(defaults.torrent_files),
            password_autofill: flag(PreferenceKey::PasswordAutofill, defaults.password_autofill),
            update_check: flag(PreferenceKey::UpdateCheck, defaults.update_check),
            search_in_pages: flag(PreferenceKey::SearchInPages, defaults.search_in_pages),
            page_text_enabled: flag(PreferenceKey::PageTextEnabled, defaults.page_text_enabled),
            page_text_fields: flag(PreferenceKey::PageTextFields, defaults.page_text_fields),
            page_text_drafts: flag(PreferenceKey::PageTextDrafts, defaults.page_text_drafts),
            archive_suggestion_weeks: text(PreferenceKey::ArchiveSuggestionWeeks)
                .and_then(|weeks| weeks.parse::<u32>().ok())
                .map_or(defaults.archive_suggestion_weeks, |weeks| {
                    weeks.min(MAX_ARCHIVE_SUGGESTION_WEEKS)
                }),
            archive_tabs_after_days: text(PreferenceKey::ArchiveTabsAfterDays)
                .and_then(|days| days.parse::<u32>().ok())
                .map_or(defaults.archive_tabs_after_days, |days| {
                    days.min(MAX_ARCHIVE_TABS_AFTER_DAYS)
                }),
            memory_limit_enabled: flag(
                PreferenceKey::MemoryLimitEnabled,
                defaults.memory_limit_enabled,
            ),
            memory_limit_gb: text(PreferenceKey::MemoryLimitGb)
                .and_then(|gigabytes| gigabytes.parse::<u32>().ok())
                .map_or(defaults.memory_limit_gb, |gigabytes| {
                    gigabytes.clamp(1, MAX_MEMORY_LIMIT_GB)
                }),
            language: text(PreferenceKey::Language).and_then(|name| Language::parse(&name)),
            archive_fallback: text(PreferenceKey::ArchiveFallback)
                .and_then(|name| ArchiveFallback::parse(&name))
                .unwrap_or(defaults.archive_fallback),
            archive_on_missing: flag(PreferenceKey::ArchiveOnMissing, defaults.archive_on_missing),
            hide_shortcut: text(PreferenceKey::HideShortcut)
                .and_then(|keys| crate::input::shortcuts::normalize(&keys))
                .unwrap_or(defaults.hide_shortcut),
            sync_server: text(PreferenceKey::SyncServer)
                .or_else(|| std::env::var("ATOLL_SYNC_SERVER").ok())
                .unwrap_or(defaults.sync_server),
            sync_mode: text(PreferenceKey::SyncMode)
                .filter(|mode| atoll_sync_client::Mode::parse(mode).is_some())
                .unwrap_or(defaults.sync_mode),
            sync_device_name: text(PreferenceKey::SyncDeviceName).unwrap_or_default(),
        }
    }

    /// Writes the value of `key` to the settings table.
    pub fn store(&self, storage: &Storage, key: PreferenceKey) {
        let flag = |value: bool| if value { "true" } else { "false" }.to_owned();
        let value = match key {
            PreferenceKey::SearchUrl => self.search_url.clone(),
            PreferenceKey::FrozenLimit => self.frozen_limit.to_string(),
            PreferenceKey::StartPage => self.start_page.clone(),
            PreferenceKey::NewTabStartPage => flag(self.new_tab_start_page),
            PreferenceKey::StartCovered => flag(self.start_covered),
            PreferenceKey::HomeButton => flag(self.home_button),
            PreferenceKey::SidebarVisible => flag(self.sidebar_visible),
            PreferenceKey::BookmarksBarVisible => flag(self.bookmarks_bar_visible),
            PreferenceKey::BookmarksBarAutoHide => flag(self.bookmarks_bar_auto_hide),
            PreferenceKey::DownloadDirectory => self
                .download_directory
                .as_ref()
                .map(|path| path.to_string_lossy().into_owned())
                .unwrap_or_default(),
            PreferenceKey::DownloadAsk => flag(self.download_ask),
            PreferenceKey::DownloadPanel => flag(self.download_panel),
            PreferenceKey::DevToolsDockedRight => flag(self.dev_tools_docked_right),
            PreferenceKey::DevToolsSize => self.dev_tools_size.to_string(),
            PreferenceKey::CookieBannersHide => flag(self.cookie_banners_hide),
            PreferenceKey::CookieBannersAnswer => flag(self.cookie_banners_answer),
            PreferenceKey::VpnEnabled => flag(self.vpn_enabled),
            PreferenceKey::VpnKind => self.vpn_kind.clone(),
            PreferenceKey::VpnConfigPath => self
                .vpn_config_path
                .as_ref()
                .map(|path| path.display().to_string())
                .unwrap_or_default(),
            PreferenceKey::VpnHost => self.vpn_host.clone(),
            PreferenceKey::VpnPort => self.vpn_port.to_string(),
            PreferenceKey::VpnUser => self.vpn_user.clone(),
            PreferenceKey::VpnPassword => self.vpn_password.clone(),
            PreferenceKey::TorrentRoute => self.torrent_route.clone(),
            PreferenceKey::TorrentDevice => self.torrent_device.clone(),
            PreferenceKey::TorrentUpload => flag(self.torrent_upload),
            PreferenceKey::TorrentFiles => self.torrent_files.clone(),
            PreferenceKey::PasswordAutofill => flag(self.password_autofill),
            PreferenceKey::UpdateCheck => flag(self.update_check),
            PreferenceKey::SearchInPages => flag(self.search_in_pages),
            PreferenceKey::PageTextEnabled => flag(self.page_text_enabled),
            PreferenceKey::PageTextFields => flag(self.page_text_fields),
            PreferenceKey::PageTextDrafts => flag(self.page_text_drafts),
            PreferenceKey::ArchiveSuggestionWeeks => self.archive_suggestion_weeks.to_string(),
            PreferenceKey::ArchiveTabsAfterDays => self.archive_tabs_after_days.to_string(),
            PreferenceKey::MemoryLimitEnabled => flag(self.memory_limit_enabled),
            PreferenceKey::MemoryLimitGb => self.memory_limit_gb.to_string(),
            PreferenceKey::Language => self
                .language
                .map(|language| language.tag().to_owned())
                .unwrap_or_default(),
            PreferenceKey::ArchiveFallback => self.archive_fallback.as_str().to_owned(),
            PreferenceKey::ArchiveOnMissing => flag(self.archive_on_missing),
            PreferenceKey::HideShortcut => self.hide_shortcut.clone(),
            PreferenceKey::SyncServer => self.sync_server.clone(),
            PreferenceKey::SyncMode => self.sync_mode.clone(),
            PreferenceKey::SyncDeviceName => self.sync_device_name.clone(),
        };
        if let Err(error) = storage.set_setting(key.storage_key(), &value) {
            tracing::warn!(%error, key = key.storage_key(), "preference could not be stored");
        }
    }

    /// The index of the configured search engine in [`SEARCH_ENGINES`], or its length for a
    /// custom address.
    pub fn search_engine_index(&self) -> usize {
        SEARCH_ENGINES
            .iter()
            .position(|engine| engine.url == self.search_url)
            .unwrap_or(SEARCH_ENGINES.len())
    }

    /// The language to use, which follows the system unless the user picked one.
    pub fn language(&self) -> Language {
        self.language.unwrap_or_else(atoll_i18n::system_language)
    }

    pub fn sync_mode(&self) -> atoll_sync_client::Mode {
        atoll_sync_client::Mode::parse(&self.sync_mode)
            .unwrap_or(atoll_sync_client::Mode::ReadWrite)
    }

    /// The name of this device for the other devices.
    pub fn sync_device_name(&self) -> String {
        let name = self.sync_device_name.trim();
        if !name.is_empty() {
            return name.to_owned();
        }
        std::fs::read_to_string("/proc/sys/kernel/hostname")
            .ok()
            .map(|host| host.trim().to_owned())
            .filter(|host| !host.is_empty())
            .unwrap_or_else(|| "Atoll".to_owned())
    }

    pub fn has_start_page(&self) -> bool {
        !self.start_page.trim().is_empty()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn preferences_survive_a_round_trip() {
        let storage = Storage::open_in_memory().unwrap();
        let preferences = Preferences {
            search_url: SEARCH_ENGINES[1].url.to_owned(),
            frozen_limit: 3,
            start_page: "https://example.org/".to_owned(),
            new_tab_start_page: true,
            start_covered: true,
            home_button: true,
            sidebar_visible: false,
            bookmarks_bar_visible: false,
            bookmarks_bar_auto_hide: true,
            download_directory: Some(PathBuf::from("/tmp/downloads")),
            download_ask: true,
            download_panel: false,
            dev_tools_docked_right: true,
            dev_tools_size: 480,
            cookie_banners_hide: false,
            cookie_banners_answer: false,
            vpn_enabled: true,
            vpn_kind: "https".to_owned(),
            vpn_config_path: Some(PathBuf::from("/tmp/mullvad.conf")),
            vpn_host: "proxy.example".to_owned(),
            vpn_port: 8443,
            vpn_user: "ich".to_owned(),
            vpn_password: "geheim".to_owned(),
            torrent_route: "device".to_owned(),
            torrent_device: "wg0".to_owned(),
            torrent_upload: false,
            torrent_files: "load".to_owned(),
            password_autofill: true,
            update_check: false,
            search_in_pages: true,
            page_text_enabled: false,
            page_text_fields: false,
            page_text_drafts: false,
            archive_suggestion_weeks: 9,
            archive_tabs_after_days: 30,
            memory_limit_enabled: false,
            memory_limit_gb: 12,
            language: Some(Language::English),
            archive_fallback: ArchiveFallback::Automatic,
            archive_on_missing: true,
            hide_shortcut: "Ctrl+Shift+H".to_owned(),
            sync_server: "https://sync.example.org".to_owned(),
            sync_mode: "read_on_demand".to_owned(),
            sync_device_name: "Laptop".to_owned(),
        };
        for key in [
            PreferenceKey::SearchUrl,
            PreferenceKey::FrozenLimit,
            PreferenceKey::StartPage,
            PreferenceKey::NewTabStartPage,
            PreferenceKey::StartCovered,
            PreferenceKey::HomeButton,
            PreferenceKey::SidebarVisible,
            PreferenceKey::BookmarksBarVisible,
            PreferenceKey::BookmarksBarAutoHide,
            PreferenceKey::DownloadDirectory,
            PreferenceKey::DownloadAsk,
            PreferenceKey::DownloadPanel,
            PreferenceKey::DevToolsDockedRight,
            PreferenceKey::DevToolsSize,
            PreferenceKey::CookieBannersHide,
            PreferenceKey::CookieBannersAnswer,
            PreferenceKey::VpnEnabled,
            PreferenceKey::VpnKind,
            PreferenceKey::VpnConfigPath,
            PreferenceKey::VpnHost,
            PreferenceKey::VpnPort,
            PreferenceKey::VpnUser,
            PreferenceKey::VpnPassword,
            PreferenceKey::TorrentRoute,
            PreferenceKey::TorrentDevice,
            PreferenceKey::TorrentUpload,
            PreferenceKey::TorrentFiles,
            PreferenceKey::PasswordAutofill,
            PreferenceKey::UpdateCheck,
            PreferenceKey::SearchInPages,
            PreferenceKey::PageTextEnabled,
            PreferenceKey::PageTextFields,
            PreferenceKey::PageTextDrafts,
            PreferenceKey::ArchiveSuggestionWeeks,
            PreferenceKey::ArchiveTabsAfterDays,
            PreferenceKey::MemoryLimitEnabled,
            PreferenceKey::MemoryLimitGb,
            PreferenceKey::Language,
            PreferenceKey::ArchiveFallback,
            PreferenceKey::ArchiveOnMissing,
            PreferenceKey::HideShortcut,
            PreferenceKey::SyncServer,
            PreferenceKey::SyncMode,
            PreferenceKey::SyncDeviceName,
        ] {
            preferences.store(&storage, key);
        }
        assert_eq!(Preferences::load(&storage), preferences);
        assert_eq!(preferences.search_engine_index(), 1);
    }

    #[test]
    fn invalid_values_fall_back_to_defaults() {
        let storage = Storage::open_in_memory().unwrap();
        storage
            .set_setting("search_url", "https://example.org")
            .unwrap();
        storage.set_setting("frozen_limit", "many").unwrap();
        let preferences = Preferences::load(&storage);
        assert_eq!(preferences, Preferences::default());
        assert_eq!(preferences.search_engine_index(), 0);
    }
}
