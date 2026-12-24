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

## You ship both halves

- `scripts/deploy_phone_link.sh` ships the PC half.
- `scripts/deploy_phone_link.sh --check` tests the PC half.
- `scripts/deploy_owner.sh` ships the phone half.
