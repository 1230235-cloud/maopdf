# Interactive Bookshelf PDF Reader

An offline-first Android PDF book reader featuring a realistic interactive spine bookshelf, automated Google Drive catalog ingestion with external metadata enrichment, cross-device reading sync, dual page-turn transitions, unified normalized highlights, and an internal reading streak engine.

## Repository Structure

```text
bookshelf-reader/
├── backend/
│   ├── apps-script/
│   │   └── Code.gs                              # Google Drive folder watcher & metadata enricher
│   └── supabase/
│       ├── migrations/
│       │   └── 001_initial_schema.sql           # PostgreSQL tables, RLS policies, and streak RPCs
│       └── functions/
│           └── download-book/
│               └── index.ts                     # Authenticated Google Drive PDF streaming proxy
└── android/                                     # Android native client (Kotlin + Jetpack Compose + Room)
    └── app/src/main/java/com/bookshelf/reader/
        ├── auth/                                # Multi-device account authentication & session store
        ├── bookshelf/                           # Realistic leather/linen/paper spine shelf & 3D pull-out
        ├── reader/                              # Page-Curl & Swipe modes, Dark/Sepia, Bookmarks & Highlights
        ├── streak/                              # Silent active reading tracker (3-min idle cutoff)
        ├── sync/                                # WorkManager offline-first cloud synchronization
        └── core/                                # Room database, Supabase HTTP/RPC client & Library theme
```

## Cloud Setup (Phase 1)

1. **Database Schema**: Execute `backend/supabase/migrations/001_initial_schema.sql` in the Supabase SQL Editor.
2. **Secure PDF Proxy**: Deploy `backend/supabase/functions/download-book/index.ts` as a Supabase Edge Function named `download-book` and set the `GOOGLE_SERVICE_ACCOUNT_JSON` secret.
3. **Catalog Ingestion**: Copy `backend/apps-script/Code.gs` into Google Apps Script, configure Script Properties (`DRIVE_FOLDER_ID`, `SUPABASE_URL`, `SUPABASE_SERVICE_ROLE_KEY`, `BOOKS_API_KEY`), run `testSetup()`, and attach a 5-minute time-driven trigger to `syncDriveFolder`.

## Android Client Setup (Phases 2–4)

1. Open the `android/` directory as an existing project in **Android Studio**.
2. Wait for Android Studio to generate `android/local.properties` (with `sdk.dir`), then append your Supabase client credentials (see `android/local.properties.example`):
   ```properties
   SUPABASE_URL=https://ospulpefcwbovfhmuwla.supabase.co
   SUPABASE_ANON_KEY=your_supabase_anon_or_publishable_key
   ```
3. Run the `app` configuration on an Android device or emulator (`API 26+`).
