---
layout: plain
permalink: /privacy
title: "Privacy Policy"
---

# Amply Privacy Policy

Amply works locally on the device. It contains no analytics, advertising, account system, or automatic data transmission.

The optional adapter-discovery tool reads Android settings through user-authorized Shizuku or Porter access. A before/after comparison is kept in memory. A report is created only when you ask for one. Known charging settings with expected values are included automatically; other changed settings are withheld unless you review and include them. The report also includes device and build details (manufacturer, model, device codename, build fingerprint, and Android SDK version), app and capture details, and the descriptions or notes you enter. You see the full report before choosing to copy it, hand it to an email app, or open a GitHub issue. A prefilled issue sends the report to GitHub in the URL when the page opens; it becomes public only if you submit the issue. If the report is too large to prefill, Amply copies it and opens a blank issue for you to paste it into.

Debug-log recording is optional and starts only after the user confirms it. A recording can include Amply events, device and Android versions, battery and cable state, and charging-control results. Logs remain in Amply's private app storage until the user explicitly shares or deletes them.

Amply uses a foreground service while a user-initiated temporary full-charge session, the optional reconnect gesture, or the optional charge alarm is active. The service observes battery level and charger connection state solely to manage one-time full charging, restore the selected protective charging policy, and — when the charge alarm is enabled — notify you to unplug once your chosen level is reached. The battery details shown in the app (level, temperature, voltage, current, health, and similar values) are read on-device from the system battery status and are never collected or transmitted, except in a support report you choose to send.

Charging history is optional and starts only after you turn it on. While it is enabled, Amply records charge measurements such as battery level, temperature, voltage, current, and charger state in its private app database to draw the in-app charge curves. These records stay on the device, are removed automatically after the retention period you choose, and can be deleted by you at any time.

On unsupported devices you can also request charge-control support by email. This is opt-in. The report contains device and build details (manufacturer, brand, model, device and product codes, and build fingerprint), Android version, battery and charger state, Amply's version and distribution channel, and the results of Amply's compatibility check. Amply does not add serial numbers, account data, or contact details to the report. If you choose email, Amply offers the report to the app you select, addressed to the developer, as a text attachment or, if the attachment cannot be created, in the message body. Amply does not send the email itself.

The Google Play version of Amply offers an optional paid upgrade. Purchases are handled entirely by Google Play; Amply never receives or stores payment details, and has no server of its own to send them to. To answer whether the upgrade is active, the app asks Google Play about the purchases on the Google account that Google Play is using for it. Locally, Amply keeps only the bookkeeping needed to keep the upgrade working during a Google Play outage: when a purchase was last confirmed and which product it was. That record stays on the device. The F-Droid/GitHub version contains no billing code at all; its unlock is a local record written after a visit to the developer's GitHub Sponsors page, and it transmits nothing.

Last updated: 2026-12-08.
