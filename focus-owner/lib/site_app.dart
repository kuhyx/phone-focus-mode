/// Whether this is the public browser build (kuhy.duckdns.org/apps).
///
/// Const, so the compiler drops what that build must not ship (sync).
const bool siteApp = bool.fromEnvironment('SITE_APP');
