# The PC runs `adb` on the phone

The PC can use `adb` on the phone from any place.
You need no `USB` lead and no `VPN`.
The phone can use its SIM card.

## You use the phone's name

You type the same line with a `USB` lead or with none:

```bash
adb -s 23181JEGR08034 shell
```

`adb devices` shows `23181JEGR08034:15555` when you use no `USB` lead.
It shows `23181JEGR08034` when you use one.
You can type the short name each time.

## The phone calls the PC

1. The `focus_owner` app calls `https://phone.kuhy.duckdns.org` and holds the line.
2. The `phone-link.service` part holds the PC end.
3. This part asks the app for one more call when `adb` wants it.
4. The app joins that call to port 5555 on the phone.

The app signs each call with the link key.
The PC keeps this key in Firebase, and the app gets it there.
This part sends 404 to all other calls.
The phone still checks the PC's `adb` key.

## A poor network does not stop a command

The phone may lose its network while a command runs.
The app then calls the PC again.
Both ends send the lost part again.
The command goes on, and you do nothing.

- The PC spots a dead line in 15 seconds.
- A command that prints nothing can hide a dead line for 8 minutes.
- The PC holds the command for 5 minutes, and then the command fails.
- A new version of the app stops each command.
- The log shows `carries on after` when the phone comes back.

## You check a lost phone

You read the log first:

```bash
journalctl --user -u phone-link -n 20
```

- `linked from` shows a good call.
- `refused` shows a bad call and its cause.
- `no signature` means that the app has no link key.
- `no Google session` means that you must sign in to `Focuser` with Google.
- `wrong signature` means that the app has an old key.
- The app gets the new key in 5 minutes.
- `adb's port is shut` means that the phone shut port 5555.

The phone shuts port 5555 each time it starts up.
The app gets the port back when the phone joins a `Wi-Fi`.
You can use each `Wi-Fi`.
You can use the `hotspot` of a second phone too.
The phone can then leave the `Wi-Fi`.
The phone keeps the port on the SIM card.
A `USB` lead gets the port back too.
Android does not give the port back on the SIM card.
The phone asks you about `wireless debugging` on a new `Wi-Fi`.
You tick `Always allow on this network` and tap `Allow`.

## You test an app without `adb`

You use this when a new start of the phone shuts `adb`.
The `focus_owner` app still joins the link with the SIM card.
It can test your own apps with no `adb`.
The PC shows that it has the `adb` key.
You put each step in its own quotes:

```bash
~/.claude/scripts/phone_test.sh "info com.kuhy.phone" "dump exits com.kuhy.phone"
~/.claude/scripts/phone_test.sh "hidden com.kuhy.phone start" "wait 5" "hidden com.kuhy.phone shot /tmp/a.jpg"
```

- You put `--mobile` first when the test must use the SIM card.
- The phone keeps its `Wi-Fi` for all the rest.
- The phone stops the test when the SIM card is off.
- `hidden` tests the app on a screen that you do not see.
- This does not change your own screen.
- The PC can do this while you lock the phone.
- The app shows your real data on it.
- The app cannot call, send or change a thing there.
- `hidden APP start` starts it and `hidden APP stop` stops it.
- You can use `shot`, `tap`, `swipe`, `type` and `back` with it.
- You make a long press with a `swipe` that ends where it starts.
- An app must have the package `hidden_screen` for this.
- Each app of the phone suite has it.
- `Camera` shows a fake image there and keeps the lens off.
- `Diagnostics` makes no sound there and does not shake the phone.

You can also use these steps:

- `info` shows the version, the network and the lock.
- `launch` starts the app on your own screen.
- `dump` shows `package`, `notices`, `exits`, `crashes` or `battery` of one app.
- `dump usage` shows how much each app drains the phone.
- `dump alarms` and `dump power` show what wakes the phone.
- `--help` shows how you write each step.

`info`, `launch` and `hidden` need no `adb`.
`dump` needs grants from `adb`.
The PC gives them when `adb` next works.
The phone then keeps them.

- The PC runs `info`, `dump` and `hidden` with no change on your screen.
- The PC asks you first for `launch`.
- You type your PIN on the phone first for `launch`.
- The PC cannot see your own screen and cannot tap on it.
- Android keeps the full `logcat` for `adb`.

## No app reads your screen

A bank can block its app when a new app reads the screen.
Android lets an app read the screen with an `accessibility service`.
The `focus_owner` app stops each `accessibility service`.

- You cannot turn one on in `Settings`.
- The app shuts one off at once when `adb` turns it on.
- Android keeps its own.
- `EnforcementAppGuard.kt` has the code for this.

## The PC keeps focus mode on

The PC starts a script on the phone each time `adb` finds it.
It starts it again each 15 minutes, in case Android stopped it.
The script does nothing while `focus_owner` has the `Device Owner` role.
It blocks the apps when that role is gone.
`focus-owner/README.md` tells you how, in `The app has lost its role`.
The script also starts the `USB` net when the app asks for it.
`focus-owner/README.md` tells you more, in `The PC can use the phone's net by USB`.
The PC runs `standin.py` and the phone runs `standin.sh`.

## You ship both halves

- `scripts/deploy_phone_link.sh` ships the PC half.
- `scripts/deploy_phone_link.sh --check` tests the PC half.
- `scripts/deploy_owner.sh` ships the phone half.
