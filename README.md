# TeleSpace

TeleSpace is a Telegram cloud-storage app for Android. Log in exactly like
Telegram — country code + phone number, then the Telegram login code (and
your two-step verification password if you have one). Your files are stored
in your own Telegram **Saved Messages**, so they stay in your own account.

## Features (v1.1)

- Telegram-style phone login for any country (searchable country-code list)
- Login code + two-step verification password steps
- Home screen with greeting, your Telegram name and profile photo (green
  active dot), search, and a Telegram Cloud storage card
- Upload photos, videos, audio and documents (up to 2 GB per file, 4 GB with
  Telegram Premium)
- Browse by category: photos, videos, documents, audio — plus your own
  folders
- Search your stored files
- Download to `Downloads/TeleSpace`, open, copy name, delete
- Profile photo at the far right of Home; tapping it opens Settings
- Settings: Theme (Light/Dark/System), Dynamic Colors, Animations,
  File Management (Show Hidden Files, Show File Extensions, Use Recycle
  Bin, Confirm Before Deleting), Security (App Lock, Private Vault),
  Sharing (Share Link), Transfer (Upload on WiFi Only), Folder Sync,
  Storage (Clear Download Cache), Advanced (Rebuild File Index),
  Privacy Policy, Contact Support, About TeleSpace Cloud, Log Out
- Bottom tabs: Home, Internal Storage (full phone browser), Cloud, Tools
  — drawn icons, selected pill and smooth tab animations
- Unlimited coloured folders; folders linked to a Telegram group/channel
  (Multiple Drives); Private Vault (PIN); Library (Photos & Videos, Music,
  People, Starred, Smart Albums, Offline Pins)
- Tools: Storage Analyzer/Insights, Large Files, Duplicates (phone + cloud),
  Recycle Bin, Downloads, Hidden Files, Compress/Extract ZIP, Apps
- Premium: Backup your entire phone (incl. WhatsApp folders), Auto Backup
  folder, split files over the Telegram cap into parts and reassemble,
  SHA-256 duplicate prevention, AES-256-GCM encrypt/decrypt, streaming play
  and inline previews, share-sheet target, persistent transfer queue with
  pause/resume, app lock (PIN/fingerprint), screenshot block, grid/list,
  sort, multi-select bulk actions, version history, dark/light theme

## Download

Latest APK: https://github.com/Kholil-143/TeleSpace/releases/latest/download/TeleSpace.apk

## Build

Telegram API credentials are injected at build time and are not stored in
this repository:

```bash
gradle assembleRelease -PTELEGRAM_API_ID=<id> -PTELEGRAM_API_HASH=<hash>
```

On GitHub Actions they come from the `TELEGRAM_API_ID` / `TELEGRAM_API_HASH`
repository secrets.

Made by Hafez Khalilur Rahman — mdkholil500a@gmail.com — Telegram @Kholil1430
