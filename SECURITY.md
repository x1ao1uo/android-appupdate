# Security Policy

## Supported versions

| Version | Supported |
| --- | --- |
| 0.2.x (current) | yes |
| < 0.2.0 | no — please upgrade |

## Reporting a vulnerability

Please **do not** open a public issue for security problems.

Report privately through GitHub's [private vulnerability reporting](https://github.com/x1ao1uo/android-appupdate/security/advisories/new)
(Security → Report a vulnerability). If that is unavailable, open an issue that
only asks for a private channel and contains no details.

Useful details to include:

- library version (`com.github.x1ao1uo:android-appupdate:<version>`)
- Android version and device vendor, plus whether the app is debuggable
- a minimal reproduction (manifest JSON, APK properties, sequence of calls)
- the impact you believe this has (e.g. install of a tampered APK, bypass of a
  verification gate, leaked data)

## What to expect

This is a volunteer-maintained library with no SLA. Reports are acknowledged as
soon as possible and fixed in the next patch release when a fix is feasible.
Please give a reasonable disclosure window before publishing details.
