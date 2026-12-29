#!/bin/bash
# config_dnsblock.sh -- domains blocked by focus-owner's on-device DNS filter.
#
# Sourced by config.sh. Exported into focus-owner/assets/policy.json by
# `python3 -m focus_policy` (dns_blocked_domains, dns_blocked_exact_hosts),
# and answered NXDOMAIN by DnsFilterVpnService on the phone. No server is
# involved.
#
# The filter is the pinned always-on VPN, and the device owner re-pins it
# every pass, so it cannot be switched off from the phone. It is the web
# layer on the unrooted Pixel 6a. At home and in the curfew the browsers are
# hidden as well, which closes the web from the other side.
#
# A DNS_BLOCK_DOMAINS entry blocks that name and every subdomain of it. List
# bare registrable domains only. A DNS_BLOCK_EXACT_HOSTS entry blocks only
# that one host.
#
# NEVER put a dollar-sign reference or a double quote in this string, not even
# in a comment: both break the list silently.
export DNS_BLOCK_DOMAINS="
# --- Food delivery: mirrors the PC list in hosts-blocker/custom_entries.hosts.
# The apps themselves are uninstalled on sight (focus_policy/banned.py); this is
# the browser path.
pyszne.pl
glovoapp.com
glovo.com
wolt.com
woltwojta.pl
bolt.eu
uber.com
ubereats.com
ubereats.pl
deliveroo.com
foodpanda.com
# Added 2026-12-29 with the ban of the apps (focus_policy/banned.py).
foodango.pl
mamyito.pl
dominospizza.pl
pizzahut.pl
kfc.pl
burgerking.pl
dagrasso.pl
pasibus.pl
upmenu.com
restaumatic.com
takeaway.com
lieferando.de
just-eat.com
just-eat.co.uk
thuisbezorgd.nl
doordash.com
grubhub.com
foodora.com
foodora.se
talabat.com
zomato.com
goflink.com
# --- Quick commerce and meal boxes (added 2026-12-20): kuhy paid Jush about
# 6.3k PLN in 2026 through the phone browser, the latest order on 2026-12-20,
# and the PC hosts list already blocks it. Kuchnia Vikinga (3.6k) was listed
# too until 2026-12-24: kuhy lifted it, its app could not log in.
jush.pl
delio.pl
delio.com.pl
lisek.app
lisek.pl
frisco.pl
# --- Allegro (added 2026-12-20): never on the phone. The personal-finance app
# sends a request for one concrete thing to the PC, which opens allegro.pl
# there 24 h later for 24 h (scripts/allegro-gate in ~/src/personal-finance).
allegro.pl
allegrolokalnie.pl
allegrostatic.com
allegroimg.com
# --- Facebook feed and Messenger WEB clients (added 2026-09-18).
# Only the web hosts, deliberately: the Messenger APP stays usable away from
# home (config.sh WHITELIST rationale) and it talks to graph./edge-mqtt./
# b-api.facebook.com, none of which is listed. A bare facebook.com entry here
# would kill the app too.
messenger.com
"

# Hosts blocked as exact entries only: these ARE the subdomains of
# facebook.com, and a domain entry would take the Messenger app with it.
export DNS_BLOCK_EXACT_HOSTS="
www.facebook.com
m.facebook.com
web.facebook.com
mbasic.facebook.com
"

# DNS-over-HTTPS resolvers, blocked in the on-device DNS filter so a browser
# cannot skip it (added 2026-12-20). The first name is Firefox's canary: it
# answers NXDOMAIN, which tells Firefox to switch its own DoH off. A DoH URL
# with a bare IP address is not covered by any name list.
export DNS_BLOCK_DOH_HOSTS="
use-application-dns.net
cloudflare-dns.com
one.one.one.one
dns.google
dns.google.com
dns64.dns.google
dns.quad9.net
dns9.quad9.net
dns10.quad9.net
dns11.quad9.net
dns.nextdns.io
dns.adguard-dns.com
dns.adguard.com
doh.opendns.com
dns.opendns.com
dns.controld.com
freedns.controld.com
doh.mullvad.net
dns.mullvad.net
doh.dns.sb
dns.sb
doh.cleanbrowsing.org
doh.libredns.gr
dns.digitale-gesellschaft.ch
doh.applied-privacy.net
dnsforge.de
doh.li
dns.twnic.tw
"
