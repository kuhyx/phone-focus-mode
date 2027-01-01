#!/system/bin/sh
# ============================================================================
# Focus mode's stand-in on the phone, for the time that Focuser has no
# device-owner role: it blocks the apps that Focuser would hide, and takes the
# role back by itself as soon as Android allows it (no account on the phone).
#
# phone_link/standin.py puts it in /data/local/tmp and starts it on every adb
# connect; a restart of the phone or of adbd ends it. It holds nothing while
# Focuser has the role: it exits at once, unless a USB tethering window is open.
#
# Usage: standin.sh start    one instance, detached; a second start is a no-op
#        standin.sh run      the loop itself
#        standin.sh anew     USB is on but gives the PC nothing: set it up again
#        standin.sh status   what it holds, for the PC
# ============================================================================

APP=com.kuhy.focus_owner
ADMIN=$APP/.FocusDeviceAdminReceiver
DIR=${STANDIN_DIR:-/data/local/tmp/focus_standin}
HELD=$DIR/held     # The apps this script suspended: only those it may free.
OFF=$DIR/off       # Those of them that it also switched off: only those it may switch on.
WANT=$DIR/want
LOCK=$DIR/lock
APK=$DIR/app.apk
USB=$DIR/usb       # There while this script has put USB into its network mode.
WIFI=$DIR/wifi     # There while this script has switched Wi-Fi off for that.
EVERY_S=20
SOON_S=2           # While he removes his accounts, the lock must follow the last one at once.
SOON_TURNS=${STANDIN_SOON_TURNS:-300}
SOON_TRY=3         # Android refuses for up to 80 s more after the last account is gone, so ask it often until then.
WAKE_TAG=FocusBanned # The app logs this when a banned app is installed (BannedApps.kt).
AGAIN_TURNS=15     # A reinstalled app is no longer suspended, so all are done again now and then.
HEAL_FIRST_S=15
HEAL_LAST_S=900

log() { echo "$(date '+%m-%d %H:%M:%S') $*" >>"$DIR/log"; }

# One notification, replaced by the next: he sees when to wait and when he may add his accounts again.
tell() { cmd notification post -S bigtext -t Focuser focus_standin "$1" >/dev/null 2>&1; }

# What the app says. By broadcast, as any `dumpsys activity service` makes Android wake all frozen apps of the phone, and
# it freezes them only 10 s later: measured on 2027-01-01, that kept each of them running for half of the time.
ask() {
	answer=$(am broadcast -n $APP/.AdbReceiver -a $APP.action.STATE 2>/dev/null | sed -n '/^owner /,/^end$/p')
	if [ -n "$answer" ]; then
		echo "$answer"
	else
		# An older app, or its service is down.
		dumpsys activity service $APP/.HomeWatchService 2>/dev/null | sed 's/^ *//; s/\r$//'
	fi
}

accounts() { dumpsys account 2>/dev/null | sed -n 's/^ *Accounts: \([0-9]*\).*/\1/p' | awk '{ n += $1 } END { print n + 0 }'; }

grants() {
	for p in DUMP PACKAGE_USAGE_STATS WRITE_SECURE_SETTINGS ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION \
		ACCESS_BACKGROUND_LOCATION POST_NOTIFICATIONS; do
		pm grant --user 0 $APP android.permission.$p >/dev/null 2>&1
	done
	appops set $APP ACTIVATE_VPN allow >/dev/null 2>&1
	dumpsys deviceidle whitelist +$APP >/dev/null 2>&1
	cmd location set-location-enabled true >/dev/null 2>&1
}

pass() { am broadcast --include-stopped-packages -n $APP/.AdbReceiver -a $APP.action.RUN >/dev/null 2>&1; }

app_path() { pm path --user 0 $APP 2>/dev/null | sed -n 's/^package://p' | head -1; }

# Keeps a copy of the app as it is now, so that an uninstall does not end focus mode.
keep_copy() {
	path=$(app_path)
	[ -n "$path" ] || return
	[ "$path" = "$(cat "$APK.from" 2>/dev/null)" ] && [ -s "$APK" ] && return
	cp "$path" "$APK.new" && mv "$APK.new" "$APK" && echo "$path" >"$APK.from"
}

heal() {
	if [ -z "$(app_path)" ] && [ -s "$APK" ]; then
		log "app gone: $(pm install --user 0 "$APK" 2>&1 | tail -1)"
	fi
	grants
	pass
}

to_app() { pm "$1" --user 0 "$app" >/dev/null 2>&1 </dev/null; }

# Blocks the apps on stdin, one by one, since one that Android refuses must not stop the rest. A suspended app is only
# grey, so it is switched off too: that takes it out of the launcher. The suspension stays the lock, because Settings can
# switch an app on again.
block() {
	pm list packages -d --user 0 >"$DIR/is_off" 2>/dev/null && known=1 || known=0
	touch "$OFF"
	while read -r app; do
		[ -n "$app" ] || continue
		to_app suspend
		# Without that list, an app that he switched off himself would look like one of ours.
		[ $known = 1 ] || continue
		grep -qxF "package:$app" "$DIR/is_off" && continue
		grep -qxF "$app" "$OFF" || echo "$app" >>"$OFF"
		to_app disable-user
	done
}

# Frees the apps on stdin again.
free() {
	touch "$OFF"
	while read -r app; do
		[ -n "$app" ] || continue
		to_app unsuspend
		grep -qxF "$app" "$OFF" || continue
		to_app enable || continue
		grep -vxF "$app" "$OFF" >"$OFF.new"
		mv "$OFF.new" "$OFF"
	done
}

# Uninstalls the banned apps that the app found, see BannedApps.kt.
remove_banned() {
	echo "$1" | sed -n 's/^remove //p' | while read -r app; do
		log "uninstall $app: $(pm uninstall "$app" 2>&1 </dev/null | tail -1)"
		[ -s "$OFF" ] && grep -vxF "$app" "$OFF" >"$OFF.new"
		[ -e "$OFF.new" ] && mv "$OFF.new" "$OFF"
	done
}

# Android shares the Wi-Fi's internet before the mobile one, and at home that is the PC's own dead line: measured on
# 2026-12-31, the PC got nothing until Wi-Fi was off, then all within 2 s. So it is off while USB runs, once per time,
# and back on after; the phone does that itself, since the PC cannot when the cable is out.
no_wifi() {
	[ ! -e "$WIFI" ] || return
	case "$(settings get global wifi_on 2>/dev/null)" in
	1 | 2) touch "$WIFI" && svc wifi disable >/dev/null 2>&1 && log "Wi-Fi off" ;;
	esac
}

wifi_back() { [ -e "$WIFI" ] && svc wifi enable >/dev/null 2>&1 && rm -f "$WIFI" && log "Wi-Fi on"; }

# Measured on 2026-12-31: now and then Android fails to attach its forwarding to the new network ("Could not attach
# program" in dumpsys tethering), and nothing passes until USB is set up again. The same when Wi-Fi came back on, since
# Android then shares that. Only for a network that this script holds, so that it still ends it when the app says so.
anew() {
	log "USB gave no internet: again"
	[ -e "$WIFI" ] && svc wifi disable >/dev/null 2>&1
	svc usb setFunctions mtp >/dev/null 2>&1
	sleep "${STANDIN_ANEW_S:-3}"
	[ -e "$USB" ] && svc usb setFunctions ncm >/dev/null 2>&1
}

# What the app says about tethering (UsbTether.kt). Only a whole answer with "usb 1" allows USB; no answer ends it.
tether() {
	case "$1" in
	*"usb 1"*end)
		no_wifi
		# Each unplugging takes USB out of this mode.
		case "$(svc usb getFunctions 2>&1)" in
		*ncm*) ;;
		*)
			[ -e "$USB" ] || log "USB tethering on"
			touch "$USB"
			svc usb setFunctions ncm >/dev/null 2>&1
			;;
		esac
		;;
	*)
		[ -e "$USB" ] && svc usb setFunctions mtp >/dev/null 2>&1 && rm -f "$USB" && log "USB tethering off"
		wifi_back
		;;
	esac
	case "$1" in *"cut wifi"*) cmd wifi stop-softap >/dev/null 2>&1 && log "hotspot off" ;; esac
	case "$1" in *"cut bluetooth"*)
		cmd bluetooth_manager disable >/dev/null 2>&1
		sleep $SOON_S
		cmd bluetooth_manager enable >/dev/null 2>&1
		log "Bluetooth tethering off"
		;;
	esac
}

# Waits for the next turn, but not longer than until a banned app is installed. $1 = when the app was asked last.
# Only the app's own lines: to read all of the phone's log takes five times the CPU.
rest() {
	timeout $EVERY_S logcat --pid="$(pidof $APP)" -T "$1" -m 1 -s $WAKE_TAG >/dev/null 2>&1
	case $? in 0 | 124) ;; *) sleep $EVERY_S ;; esac
}

# Brings the phone to $WANT. $1 = all: block also what should be blocked already.
sync() {
	touch "$HELD"
	comm -23 "$HELD" "$WANT" >"$DIR/free"
	if [ "$1" = all ]; then cat "$WANT" >"$DIR/block"; else comm -13 "$HELD" "$WANT" >"$DIR/block"; fi
	# Written first: if this dies half-way, the next one frees too much, never too little.
	sort -u "$HELD" "$WANT" >"$HELD.new" && mv "$HELD.new" "$HELD"
	free <"$DIR/free"
	block <"$DIR/block"
	cp "$WANT" "$HELD.new" && mv "$HELD.new" "$HELD"
	[ -s "$DIR/free" ] && log "freed $(wc -l <"$DIR/free")"
	[ "$1" = all ] || { [ -s "$DIR/block" ] && log "blocked $(wc -l <"$DIR/block")"; }
}

# The role is back, so the app hides the apps itself; a suspension left behind would block them for ever.
let_go() {
	[ -s "$HELD" ] || return
	pass
	sleep "${STANDIN_PASS_S:-30}"
	free <"$HELD"
	log "the app has the role: freed $(wc -l <"$HELD")"
	rm -f "$HELD"
}

take_role() {
	dpm_said=$(dpm set-device-owner --user 0 $ADMIN 2>&1 | grep -E -m1 "^Success|Exception:" | cut -c1-200)
	[ "$1 $dpm_said" = "$last_said" ] || log "role, $1 accounts: $dpm_said"
	last_said="$1 $dpm_said"
	case "$dpm_said" in Success*) return 0 ;; esac
	return 1
}

run() {
	tried=none waited=0 soon=0 turn=0 heal_s=$HEAL_FIRST_S
	grants
	keep_copy
	pass
	me=$(cksum <"$0")
	while :; do
		# The PC pushed a newer script: go on as that one. exec closes the lock, so it can take it again.
		[ "$(cksum <"$0")" = "$me" ] || exec sh "$0" run
		asked=$(date '+%m-%d %H:%M:%S.000')
		said=$(ask)
		case "$said" in
		*"owner 1"*)
			tether "$said"
			let_go
			case "$said" in *"usb 1"*end) rest "$asked" && continue ;; esac
			return
			;;
		esac
		tether "$said"
		remove_banned "$said"
		left=$(accounts)
		try=0
		if [ "$left" != "$tried" ]; then
			try=1 waited=0
			# He is removing accounts, or had just removed the last one when this script started.
			if [ "$tried" != none ] || [ "$left" = 0 ]; then soon=$SOON_TURNS; fi
			if [ "$left" = 0 ]; then
				tell "No account left. Wait about a minute, do not add one yet."
			elif [ "$tried" = 0 ]; then
				tell "Too early: an account is back before the lock. Remove it again."
			fi
			tried=$left
		elif [ "$left" = 0 ]; then
			# Refused without an account: Android has not noticed yet, or a second user is in the way.
			waited=$((waited + 1))
			if [ $soon -gt 0 ]; then often=$SOON_TRY; else often=$AGAIN_TURNS; fi
			[ $((waited % often)) = 0 ] && try=1
		fi
		if [ $try = 1 ] && take_role "$left"; then
			tell "The lock is back. You can add your accounts now."
			pass
			continue
		fi
		case "$said" in
		*"list 1"*end)
			heal_s=$HEAL_FIRST_S
			echo "$said" | sed -n 's/^hide //p' | sort -u >"$WANT"
			if [ $((turn % AGAIN_TURNS)) = 0 ]; then
				keep_copy
				sync all
			else sync; fi
			turn=$((turn + 1))
			;;
		*"list 0"*end) ;; # No pass has decided yet: hold what is held.
		*)
			log "no answer from the app: healing, next in $heal_s s"
			heal
			sleep $heal_s
			heal_s=$((heal_s * 2))
			[ $heal_s -gt $HEAL_LAST_S ] && heal_s=$HEAL_LAST_S
			continue
			;;
		esac
		if [ $soon -gt 0 ]; then
			soon=$((soon - 1))
			sleep $SOON_S
		else rest "$asked"; fi
	done
}

# The lock goes with the process, so a killed one never blocks the next.
alone() { exec 9>"$LOCK" && flock -n 9 9>&9; }

mkdir -p "$DIR"
case "${1:-start}" in
start)
	[ -n "$(app_path)" ] || [ -s "$APK" ] || echo "no app" # phone_link/standin.py then sends one.
	setsid nohup sh "$0" run >/dev/null 2>&1 </dev/null &
	;;
run)
	alone || exit 0
	tail -n 200 "$DIR/log" >"$DIR/log.new" 2>/dev/null && mv "$DIR/log.new" "$DIR/log"
	run
	;;
anew) anew ;;
status)
	alone && echo "running 0" || echo "running 1"
	ask | grep -E '^(owner|list) '
	echo "accounts $(accounts)"
	echo "held $(cat "$HELD" 2>/dev/null | wc -l)"
	tail -n 5 "$DIR/log" 2>/dev/null
	;;
esac
