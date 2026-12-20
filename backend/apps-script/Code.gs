/**
 * Interactive Bookshelf PDF Reader — Google Drive Ingestion Worker
 * Runtime: Google Apps Script (V8)
 *
 * Required Script Properties (Project Settings -> Script Properties):
 *   - DRIVE_FOLDER_ID           : ID of the private Google Drive folder holding PDFs
 *   - SUPABASE_URL              : e.g. https://xyzcompany.supabase.co
 *   - SUPABASE_SERVICE_ROLE_KEY : Supabase secret service_role key (server-only)
 *   - BOOKS_API_KEY             : (Optional) Google Books API key
 */

const SPINE_PALETTES = [
  { texture: 'leather', base_color_hex: '#4A1C1C', foil_color_hex: '#D4AF37', band_style: 'classic_ribbed' },
  { texture: 'leather', base_color_hex: '#1B3B2B', foil_color_hex: '#E5C158', band_style: 'classic_ribbed' },
  { texture: 'leather', base_color_hex: '#1C2A44', foil_color_hex: '#D8DEE9', band_style: 'double_rule' },
  { texture: 'leather', base_color_hex: '#3E2723', foil_color_hex: '#E0C097', band_style: 'classic_ribbed' },
  { texture: 'linen',   base_color_hex: '#2F3E46', foil_color_hex: '#F4F1DE', band_style: 'minimal' },
  { texture: 'linen',   base_color_hex: '#5C4033', foil_color_hex: '#F2CC8F', band_style: 'double_rule' },
  { texture: 'linen',   base_color_hex: '#3D405B', foil_color_hex: '#F4F1DE', band_style: 'minimal' },
  { texture: 'aged_paper', base_color_hex: '#6B4F3A', foil_color_hex: '#F5E6CA', band_style: 'vintage_frame' }
];

/**
 * Main entry point for the 5-minute time-driven trigger.
 * Detects newly uploaded PDFs in Drive, enriches metadata, and upserts to Supabase.
 */
function syncDriveFolder() {
  syncDriveFolderInternal_(false);
}

/**
 * Manual entry point: ignores cached Drive snapshot signature and forces a sync check.
 */
function forceFullResync() {
  syncDriveFolderInternal_(true);
}

function syncDriveFolderInternal_(forceCheck) {
  const config = loadConfig_();
  const folder = DriveApp.getFolderById(config.driveFolderId);
  Logger.log('Scanning Drive folder: "%s" (ID: %s)', folder.getName(), folder.getId());

  const discovery = {
    pdfEntries: [],
    updateFolders: [],
    skippedItems: [],
    visitedFolders: new Set()
  };
  collectPdfFilesRecursive_(folder, discovery, 0, null);

  // Fast no-op check using zero urlfetch quota when Drive contents have not changed
  const props = PropertiesService.getScriptProperties();
  const currentSignature = computeDriveSignature_(discovery);
  if (!forceCheck && props.getProperty('LAST_SYNC_SIGNATURE') === currentSignature) {
    Logger.log(
      'No Drive changes detected (%s PDF(s)). Skipped remote calls to preserve daily urlfetch quota.',
      discovery.pdfEntries.length
    );
    return;
  }

  const existingByDriveId = fetchExistingBooksMap_(config);
  const runtimeState = { disableBooksApiKey: false };

  let scannedCount = discovery.pdfEntries.length;
  let ingestedCount = 0;
  let movedSagaCount = 0;

  if (scannedCount === 0 && discovery.skippedItems.length > 0) {
    Logger.log('No PDFs matched, but found non-PDF items: %s', discovery.skippedItems.join(', '));
  }

  for (let i = 0; i < discovery.pdfEntries.length; i++) {
    const entry = discovery.pdfEntries[i];
    const file = entry.file;
    const folderSeriesName = entry.seriesName;
    const driveFileId = file.getId();
    const fileName = file.getName();
    const parsed = parseBookFileName_(fileName);
    const detectedSeriesName = folderSeriesName || null;
    const detectedSeriesIndex = parsed.seriesIndex;

    const existing = existingByDriveId.get(driveFileId);

    if (existing) {
      // Never infinitely re-query external APIs for already-ingested files with the same name
      const sameFile = existing.file_name === fileName;
      if (existing.manual_override && sameFile) {
        continue;
      }

      const sameSeries =
        (existing.series_name || null) === detectedSeriesName &&
        (existing.series_index === null ? null : Number(existing.series_index)) === detectedSeriesIndex;

      if (sameFile && sameSeries) {
        continue;
      }

      // Fast path: file simply moved into/out of a Saga subfolder in Google Drive
      if (sameFile && !existing.manual_override && !sameSeries) {
        patchBookSeriesInSupabase_(driveFileId, detectedSeriesName, detectedSeriesIndex, config);
        existing.series_name = detectedSeriesName;
        existing.series_index = detectedSeriesIndex;
        movedSagaCount++;
        continue;
      }
    }

    const fileSizeBytes = file.getSize();

    Logger.log(
      'Processing PDF: "%s" (Title="%s", Author="%s", Saga="%s", Vol=%s)',
      fileName,
      parsed.title,
      parsed.author || 'N/A',
      detectedSeriesName || 'Standalone',
      detectedSeriesIndex !== null ? detectedSeriesIndex : 'N/A'
    );

    const enriched = enrichBookMetadata_(
      parsed.title,
      parsed.author,
      runtimeState.disableBooksApiKey ? '' : config.booksApiKey,
      runtimeState
    );
    const spineStyle = generateSpineStyle_(driveFileId);

    const finalSeriesName =
      existing && existing.manual_override ? existing.series_name : detectedSeriesName;
    const finalSeriesIndex =
      existing && existing.manual_override ? existing.series_index : detectedSeriesIndex;

    const payload = {
      drive_file_id: driveFileId,
      file_name: fileName,
      title: parsed.title || enriched.title,
      author: parsed.author || enriched.author || 'Unknown Author',
      synopsis: enriched.synopsis || null,
      genre: enriched.genre || 'General',
      published_year: enriched.publishedYear || null,
      page_count: enriched.pageCount || null,
      cover_url: null, // Cover is rendered directly from page 1 of the PDF
      file_size_bytes: fileSizeBytes,
      spine_style: spineStyle,
      series_name: finalSeriesName,
      series_index: finalSeriesName ? finalSeriesIndex : null,
      metadata_source: enriched.source,
      needs_review: enriched.source === 'filename'
    };

    upsertBookToSupabase_(payload, config);
    existingByDriveId.set(driveFileId, {
      file_name: fileName,
      series_name: payload.series_name,
      series_index: payload.series_index,
      needs_review: payload.needs_review,
      manual_override: Boolean(existing && existing.manual_override)
    });
    ingestedCount++;
    Utilities.sleep(300);
  }

  // Prune books that were removed or trashed from Google Drive
  const discoveredDriveIds = new Set();
  for (let i = 0; i < discovery.pdfEntries.length; i++) {
    discoveredDriveIds.add(discovery.pdfEntries[i].file.getId());
  }
  const removedDriveIds = [];
  existingByDriveId.forEach(function (_, driveId) {
    if (!discoveredDriveIds.has(driveId)) {
      removedDriveIds.push(driveId);
    }
  });
  let removedCount = 0;
  if (removedDriveIds.length > 0) {
    removedCount = deleteBooksByDriveIds_(removedDriveIds, config);
  }

  let apkSyncedCount = 0;
  if (discovery.updateFolders.length > 0) {
    apkSyncedCount = syncApkUpdateFolders_(discovery.updateFolders, config);
  }

  props.setProperty('LAST_SYNC_SIGNATURE', currentSignature);

  Logger.log(
    'Sync complete. Scanned: %s PDF(s), Newly ingested: %s, Saga updated: %s, Removed: %s, APK releases synced: %s.',
    scannedCount,
    ingestedCount,
    movedSagaCount,
    removedCount,
    apkSyncedCount
  );
}

/**
 * Computes a deterministic snapshot signature of all Drive PDFs and APK updates
 * using only DriveApp (zero urlfetch quota consumed).
 */
function computeDriveSignature_(discovery) {
  const parts = [];
  for (let i = 0; i < discovery.pdfEntries.length; i++) {
    const entry = discovery.pdfEntries[i];
    parts.push('P|' + entry.file.getId() + '|' + entry.file.getName() + '|' + (entry.seriesName || ''));
  }
  for (let f = 0; f < discovery.updateFolders.length; f++) {
    const files = discovery.updateFolders[f].getFiles();
    while (files.hasNext()) {
      const file = files.next();
      if (!file.isTrashed() && /\.apk$/i.test(file.getName())) {
        parts.push('A|' + file.getId() + '|' + file.getName());
      }
    }
  }
  parts.sort();
  const joined = parts.join('\n');
  const digest = Utilities.computeDigest(Utilities.DigestAlgorithm.SHA_256, joined);
  return Utilities.base64Encode(digest);
}

/**
 * Recursively collects PDF files across the root folder and subfolders.
 * Any subfolder inside the root library folder acts automatically as the Saga name.
 */
function collectPdfFilesRecursive_(folder, discovery, depth, currentSeriesName) {
  if (depth > 5) {
    return;
  }
  const folderId = folder.getId();
  if (discovery.visitedFolders.has(folderId)) {
    return;
  }
  discovery.visitedFolders.add(folderId);

  const files = folder.getFiles();
  while (files.hasNext()) {
    let file = files.next();
    if (file.isTrashed()) {
      continue;
    }

    let mime = file.getMimeType();
    if (mime === 'application/vnd.google-apps.shortcut') {
      try {
        const targetId = file.getTargetId();
        if (targetId) {
          file = DriveApp.getFileById(targetId);
          mime = file.getMimeType();
        }
      } catch (err) {
        Logger.log('Skipping inaccessible shortcut "%s": %s', file.getName(), err);
        continue;
      }
    }

    const name = file.getName();
    const isPdf =
      mime === MimeType.PDF ||
      mime === 'application/pdf' ||
      mime === 'application/x-pdf' ||
      /\.pdf$/i.test(name);

    if (isPdf) {
      discovery.pdfEntries.push({
        file: file,
        seriesName: currentSeriesName
      });
    } else if (discovery.skippedItems.length < 20) {
      discovery.skippedItems.push(name + ' [' + mime + ']');
    }
  }

  const subFolders = folder.getFolders();
  while (subFolders.hasNext()) {
    const sub = subFolders.next();
    if (!sub.isTrashed()) {
      const trimmedSub = sub.getName().trim();
      const lowerSub = trimmedSub.toLowerCase();
      if (lowerSub === '_updates' || lowerSub === '_apk' || lowerSub === 'updates') {
        discovery.updateFolders.push(sub);
        continue;
      }
      const nextSeriesName = trimmedSub || currentSeriesName;
      collectPdfFilesRecursive_(sub, discovery, depth + 1, nextSeriesName);
    }
  }
}

/**
 * Run this once manually from the Apps Script editor to verify credentials and connectivity.
 */
function testSetup() {
  const config = loadConfig_();
  const folder = DriveApp.getFolderById(config.driveFolderId);
  Logger.log('Drive folder accessible: "%s"', folder.getName());

  const existingByDriveId = fetchExistingBooksMap_(config);
  Logger.log('Supabase connection healthy. Books currently registered: %s', existingByDriveId.size);
}

function loadConfig_() {
  const props = PropertiesService.getScriptProperties();
  const driveFolderId = normalizeDriveFolderId_(props.getProperty('DRIVE_FOLDER_ID') || '');
  const supabaseUrl = normalizeSupabaseUrl_(props.getProperty('SUPABASE_URL') || '');
  const supabaseKey = (props.getProperty('SUPABASE_SERVICE_ROLE_KEY') || '').trim();
  const booksApiKey = (props.getProperty('BOOKS_API_KEY') || '').trim();

  if (!driveFolderId || !supabaseUrl || !supabaseKey) {
    throw new Error(
      'Missing required Script Properties. Ensure DRIVE_FOLDER_ID, SUPABASE_URL, and SUPABASE_SERVICE_ROLE_KEY are configured.'
    );
  }

  return {
    driveFolderId: driveFolderId,
    supabaseUrl: supabaseUrl,
    supabaseKey: supabaseKey,
    booksApiKey: booksApiKey
  };
}

/**
 * Normalizes SUPABASE_URL whether given as a full URL ("https://ref.supabase.co")
 * or as a bare Supabase project reference ID ("ref").
 */
function normalizeSupabaseUrl_(rawInput) {
  let cleaned = (rawInput || '').trim().replace(/\/+$/, '');
  if (!cleaned) {
    return '';
  }
  if (/^[a-z0-9]{15,30}$/i.test(cleaned)) {
    return 'https://' + cleaned + '.supabase.co';
  }
  if (!/^https?:\/\//i.test(cleaned)) {
    cleaned = 'https://' + cleaned;
  }
  return cleaned;
}

/**
 * Extracts a clean Drive folder ID even if a full Drive URL or trailing query
 * string (e.g. "?hl=es_419") was pasted into Script Properties.
 */
function normalizeDriveFolderId_(rawInput) {
  let cleaned = (rawInput || '').trim();
  const folderMatch = cleaned.match(/\/folders\/([a-zA-Z0-9_-]+)/);
  if (folderMatch) {
    return folderMatch[1];
  }
  cleaned = cleaned.split('?')[0].split('#')[0].replace(/\/+$/, '');
  return cleaned;
}

/**
 * Parses "[Vol] Title - Author.pdf" (supports hyphen, en-dash, or em-dash)
 * and extracts an optional volume number (e.g. "1.", "02 -", "#3", "Tomo 4").
 */
function parseBookFileName_(fileName) {
  const withoutExt = fileName.replace(/\.pdf$/i, '').replace(/_/g, ' ').replace(/\s+/g, ' ').trim();
  const leadCheck = extractLeadingVolume_(withoutExt);
  const workingText = leadCheck.index !== null ? leadCheck.rest : withoutExt;
  let seriesIndex = leadCheck.index;

  const parts = workingText.split(/\s+[-–—]\s+/);

  if (parts.length >= 2) {
    let title = parts[0].trim();
    let author = parts.slice(1).join(' - ').trim();

    if (seriesIndex === null) {
      const authorVol = extractLeadingVolume_(author);
      if (authorVol.index !== null) {
        seriesIndex = authorVol.index;
        author =
          normalizeTextForCompare_(authorVol.rest) === normalizeTextForCompare_(title)
            ? ''
            : authorVol.rest;
      }
    }

    return {
      title: title || 'Untitled Book',
      author: author,
      seriesIndex: seriesIndex
    };
  }

  return {
    title: workingText || 'Untitled Book',
    author: '',
    seriesIndex: seriesIndex
  };
}

function extractLeadingVolume_(text) {
  const trimmed = (text || '').trim();
  const explicitTag = trimmed.match(
    /^(?:#|vol\.?|volume|tomo|libro|book)\s*(\d{1,3}(?:\.\d{1,2})?)\s*(?:[.)\-–—:]+\s*|\s+)(.+)$/i
  );
  if (explicitTag) {
    return { index: parseFloat(explicitTag[1]), rest: explicitTag[2].trim() };
  }

  const numericPrefix = trimmed.match(
    /^\[?(\d{1,2}(?:\.\d{1,2})?)\]?\s*[.):\-–—]+\s*(.+)$/
  );
  if (numericPrefix) {
    return { index: parseFloat(numericPrefix[1]), rest: numericPrefix[2].trim() };
  }

  return { index: null, rest: trimmed };
}

function normalizeTextForCompare_(text) {
  return (text || '')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, ' ')
    .trim();
}

function enrichBookMetadata_(title, author, booksApiKey, runtimeState) {
  const state = runtimeState || { disableBooksApiKey: false };
  let fromGoogle = fetchFromGoogleBooks_(title, author, state.disableBooksApiKey ? '' : booksApiKey, state);
  if (!fromGoogle && author) {
    fromGoogle = fetchFromGoogleBooks_(title, '', state.disableBooksApiKey ? '' : booksApiKey, state);
  }

  if (fromGoogle) {
    if (!fromGoogle.synopsis || !fromGoogle.pageCount) {
      let supplement = fetchFromOpenLibrary_(title, author);
      if (!supplement && author) {
        supplement = fetchFromOpenLibrary_(title, '');
      }
      if (supplement) {
        fromGoogle.synopsis = fromGoogle.synopsis || supplement.synopsis;
        fromGoogle.coverUrl = fromGoogle.coverUrl || supplement.coverUrl;
        fromGoogle.pageCount = fromGoogle.pageCount || supplement.pageCount;
        fromGoogle.publishedYear = fromGoogle.publishedYear || supplement.publishedYear;
        if (fromGoogle.genre === 'General' && supplement.genre) {
          fromGoogle.genre = supplement.genre;
        }
      }
    }
    return fromGoogle;
  }

  let fromOpenLib = fetchFromOpenLibrary_(title, author);
  if (!fromOpenLib && author) {
    fromOpenLib = fetchFromOpenLibrary_(title, '');
  }
  if (fromOpenLib) {
    return fromOpenLib;
  }

  return {
    title: title,
    author: author || 'Unknown Author',
    synopsis: null,
    genre: 'General',
    publishedYear: null,
    pageCount: null,
    coverUrl: null,
    source: 'filename'
  };
}

function fetchFromGoogleBooks_(title, author, booksApiKey, runtimeState) {
  try {
    let query = 'intitle:' + title;
    if (author) {
      query += '+inauthor:' + author;
    }

    const baseUrl =
      'https://www.googleapis.com/books/v1/volumes?printType=books&maxResults=3&q=' +
      encodeURIComponent(query);

    let res = UrlFetchApp.fetch(
      booksApiKey ? baseUrl + '&key=' + encodeURIComponent(booksApiKey) : baseUrl,
      { muteHttpExceptions: true }
    );

    if (res.getResponseCode() === 403 && booksApiKey) {
      Logger.log('BOOKS_API_KEY returned HTTP 403; disabling key for this run and retrying without key.');
      if (runtimeState) {
        runtimeState.disableBooksApiKey = true;
      }
      res = UrlFetchApp.fetch(baseUrl, { muteHttpExceptions: true });
    }

    if (res.getResponseCode() !== 200) {
      Logger.log('Google Books API returned HTTP %s', res.getResponseCode());
      return null;
    }

    const data = JSON.parse(res.getContentText());
    if (!data.items || data.items.length === 0) {
      return null;
    }

    const info = data.items[0].volumeInfo || {};
    let coverUrl = null;
    if (info.imageLinks) {
      coverUrl = info.imageLinks.thumbnail || info.imageLinks.smallThumbnail || null;
      if (coverUrl) {
        coverUrl = coverUrl.replace(/^http:\/\//i, 'https://').replace('&edge=curl', '');
      }
    }

    const yearMatch = (info.publishedDate || '').match(/\b(\d{4})\b/);

    return {
      title: info.title || title,
      author: Array.isArray(info.authors) && info.authors.length > 0 ? info.authors.join(', ') : author,
      synopsis: stripHtml_(info.description || ''),
      genre: Array.isArray(info.categories) && info.categories.length > 0 ? info.categories[0] : 'General',
      publishedYear: yearMatch ? parseInt(yearMatch[1], 10) : null,
      pageCount: info.pageCount && info.pageCount > 0 ? info.pageCount : null,
      coverUrl: coverUrl,
      source: 'google_books'
    };
  } catch (err) {
    if (String(err).toLowerCase().indexOf('urlfetch') !== -1) {
      throw new Error('Google Apps Script daily urlfetch quota exhausted. Wait for quota reset before re-running.');
    }
    Logger.log('Google Books lookup error: %s', err);
    return null;
  }
}

function fetchFromOpenLibrary_(title, author) {
  try {
    let url = 'https://openlibrary.org/search.json?limit=3&title=' + encodeURIComponent(title);
    if (author) {
      url += '&author=' + encodeURIComponent(author);
    }

    const res = UrlFetchApp.fetch(url, { muteHttpExceptions: true });
    if (res.getResponseCode() !== 200) {
      return null;
    }

    const data = JSON.parse(res.getContentText());
    if (!data.docs || data.docs.length === 0) {
      return null;
    }

    const doc = data.docs[0];
    let synopsis = null;

    if (doc.key) {
      const workRes = UrlFetchApp.fetch('https://openlibrary.org' + doc.key + '.json', {
        muteHttpExceptions: true
      });
      if (workRes.getResponseCode() === 200) {
        const work = JSON.parse(workRes.getContentText());
        if (typeof work.description === 'string') {
          synopsis = work.description.trim();
        } else if (work.description && typeof work.description.value === 'string') {
          synopsis = work.description.value.trim();
        }
      }
    }

    return {
      title: doc.title || title,
      author:
        Array.isArray(doc.author_name) && doc.author_name.length > 0
          ? doc.author_name.join(', ')
          : author,
      synopsis: synopsis,
      genre: Array.isArray(doc.subject) && doc.subject.length > 0 ? doc.subject[0] : 'General',
      publishedYear: doc.first_publish_year || null,
      pageCount: doc.number_of_pages_median && doc.number_of_pages_median > 0 ? doc.number_of_pages_median : null,
      coverUrl: doc.cover_i ? 'https://covers.openlibrary.org/b/id/' + doc.cover_i + '-L.jpg' : null,
      source: 'open_library'
    };
  } catch (err) {
    if (String(err).toLowerCase().indexOf('urlfetch') !== -1) {
      throw new Error('Google Apps Script daily urlfetch quota exhausted. Wait for quota reset before re-running.');
    }
    Logger.log('Open Library lookup error: %s', err);
    return null;
  }
}

function stripHtml_(raw) {
  if (!raw) {
    return null;
  }
  const cleaned = raw.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();
  return cleaned.length > 0 ? cleaned : null;
}

/**
 * Deterministically assigns a realistic spine texture, binding palette, and subtle height
 * ratio [0.93 .. 1.03] from the Drive file ID so every device renders the exact same shelf.
 */
function generateSpineStyle_(seed) {
  let hash = 2166136261;
  for (let i = 0; i < seed.length; i++) {
    hash ^= seed.charCodeAt(i);
    hash = Math.imul(hash, 16777619);
  }
  const unsigned = hash >>> 0;
  const palette = SPINE_PALETTES[unsigned % SPINE_PALETTES.length];
  const heightStep = (unsigned >>> 8) % 11; // 0..10 -> 0.93..1.03
  const heightRatio = Number((0.93 + heightStep * 0.01).toFixed(2));

  return {
    texture: palette.texture,
    base_color_hex: palette.base_color_hex,
    foil_color_hex: palette.foil_color_hex,
    band_style: palette.band_style,
    height_ratio: heightRatio
  };
}

function buildSupabaseHeaders_(supabaseKey, extraHeaders) {
  const headers = {
    apikey: supabaseKey
  };
  // Legacy JWT keys start with "eyJ" and also use Authorization: Bearer;
  // modern "sb_secret_..." keys authenticate solely via the apikey header.
  if (supabaseKey.indexOf('eyJ') === 0) {
    headers.Authorization = 'Bearer ' + supabaseKey;
  }
  if (extraHeaders) {
    const keys = Object.keys(extraHeaders);
    for (let i = 0; i < keys.length; i++) {
      headers[keys[i]] = extraHeaders[keys[i]];
    }
  }
  return headers;
}

function fetchExistingBooksMap_(config) {
  const url =
    config.supabaseUrl +
    '/rest/v1/books?select=drive_file_id,file_name,series_name,series_index,needs_review,manual_override&limit=10000';
  const res = UrlFetchApp.fetch(url, {
    method: 'get',
    headers: buildSupabaseHeaders_(config.supabaseKey),
    muteHttpExceptions: true
  });

  if (res.getResponseCode() < 200 || res.getResponseCode() >= 300) {
    throw new Error(
      'Failed to query Supabase books table (HTTP ' + res.getResponseCode() + '): ' + res.getContentText()
    );
  }

  const rows = JSON.parse(res.getContentText());
  const bookMap = new Map();
  for (let i = 0; i < rows.length; i++) {
    if (rows[i].drive_file_id) {
      bookMap.set(rows[i].drive_file_id, {
        file_name: rows[i].file_name || '',
        series_name: rows[i].series_name || null,
        series_index: rows[i].series_index === null || rows[i].series_index === undefined ? null : Number(rows[i].series_index),
        needs_review: Boolean(rows[i].needs_review),
        manual_override: Boolean(rows[i].manual_override)
      });
    }
  }
  return bookMap;
}

function patchBookSeriesInSupabase_(driveFileId, seriesName, seriesIndex, config) {
  const url =
    config.supabaseUrl + '/rest/v1/books?drive_file_id=eq.' + encodeURIComponent(driveFileId);
  const body = {
    series_name: seriesName,
    series_index: seriesName ? seriesIndex : null
  };
  const res = UrlFetchApp.fetch(url, {
    method: 'patch',
    contentType: 'application/json',
    headers: buildSupabaseHeaders_(config.supabaseKey, {
      Prefer: 'return=minimal'
    }),
    payload: JSON.stringify(body),
    muteHttpExceptions: true
  });

  if (res.getResponseCode() < 200 || res.getResponseCode() >= 300) {
    throw new Error(
      'Failed to update saga for "' +
        driveFileId +
        '" (HTTP ' +
        res.getResponseCode() +
        '): ' +
        res.getContentText()
    );
  }
}

function upsertBookToSupabase_(payload, config) {
  const url = config.supabaseUrl + '/rest/v1/books?on_conflict=drive_file_id';
  const res = UrlFetchApp.fetch(url, {
    method: 'post',
    contentType: 'application/json',
    headers: buildSupabaseHeaders_(config.supabaseKey, {
      Prefer: 'resolution=merge-duplicates,return=minimal'
    }),
    payload: JSON.stringify(payload),
    muteHttpExceptions: true
  });

  if (res.getResponseCode() < 200 || res.getResponseCode() >= 300) {
    throw new Error(
      'Failed to upsert book "' +
        payload.title +
        '" (HTTP ' +
        res.getResponseCode() +
        '): ' +
        res.getContentText()
    );
  }
}

/**
 * Scans `_updates` / `_apk` subfolders inside the Drive library root and registers
 * new APK releases into `public.app_releases`.
 * Expected naming pattern: `maopdf-1.0.1.apk` or `maopdf-1.1.0 - Release notes.apk`
 */
function syncApkUpdateFolders_(updateFolders, config) {
  let existingReleaseIds;
  try {
    existingReleaseIds = fetchExistingReleaseIds_(config);
  } catch (err) {
    Logger.log('Skipping APK release sync (ensure 004_private_app_updates.sql is applied): %s', err);
    return 0;
  }

  let synced = 0;
  for (let f = 0; f < updateFolders.length; f++) {
    const folder = updateFolders[f];
    const files = folder.getFiles();
    while (files.hasNext()) {
      const file = files.next();
      if (file.isTrashed()) continue;

      const name = file.getName();
      if (!/\.apk$/i.test(name)) continue;

      const driveFileId = file.getId();
      if (existingReleaseIds.has(driveFileId)) continue;

      const parsed = parseApkReleaseFileName_(name);
      if (!parsed) {
        Logger.log('Skipping APK "%s": include a semantic version like maopdf-1.0.1.apk', name);
        continue;
      }

      const payload = {
        drive_file_id: driveFileId,
        file_name: name,
        version_code: parsed.versionCode,
        version_name: parsed.versionName,
        release_notes: parsed.releaseNotes,
        file_size_bytes: file.getSize(),
        is_active: true
      };

      upsertAppReleaseToSupabase_(payload, config);
      existingReleaseIds.add(driveFileId);
      synced++;
    }
  }
  return synced;
}

/**
 * Parses `maopdf-1.0.1.apk` -> versionName="1.0.1", versionCode=10001 (major*10000 + minor*100 + patch)
 * Optional release notes after ` - `: `maopdf-1.1.0 - Faster page rendering.apk`
 */
function parseApkReleaseFileName_(fileName) {
  const withoutExt = (fileName || '').replace(/\.apk$/i, '').trim();
  const dashSplit = withoutExt.split(/\s+[-–—]\s+/);
  const head = dashSplit[0];
  const releaseNotes = dashSplit.length >= 2 ? dashSplit.slice(1).join(' - ').trim() : null;

  const semverMatch = head.match(/v?(\d+)\.(\d+)(?:\.(\d+))?/i);
  if (semverMatch) {
    const major = parseInt(semverMatch[1], 10);
    const minor = parseInt(semverMatch[2], 10);
    const patch = semverMatch[3] ? parseInt(semverMatch[3], 10) : 0;
    const versionCode = major * 10000 + minor * 100 + patch;
    if (versionCode > 0) {
      return {
        versionName: major + '.' + minor + '.' + patch,
        versionCode: versionCode,
        releaseNotes: releaseNotes
      };
    }
  }

  return null;
}

function fetchExistingReleaseIds_(config) {
  const url = config.supabaseUrl + '/rest/v1/app_releases?select=drive_file_id&limit=1000';
  const res = UrlFetchApp.fetch(url, {
    method: 'get',
    headers: buildSupabaseHeaders_(config.supabaseKey),
    muteHttpExceptions: true
  });

  if (res.getResponseCode() < 200 || res.getResponseCode() >= 300) {
    throw new Error('HTTP ' + res.getResponseCode() + ': ' + res.getContentText());
  }

  const rows = JSON.parse(res.getContentText());
  const set = new Set();
  for (let i = 0; i < rows.length; i++) {
    if (rows[i].drive_file_id) set.add(rows[i].drive_file_id);
  }
  return set;
}

function upsertAppReleaseToSupabase_(payload, config) {
  const url = config.supabaseUrl + '/rest/v1/app_releases?on_conflict=drive_file_id';
  const res = UrlFetchApp.fetch(url, {
    method: 'post',
    contentType: 'application/json',
    headers: buildSupabaseHeaders_(config.supabaseKey, {
      Prefer: 'resolution=merge-duplicates,return=minimal'
    }),
    payload: JSON.stringify(payload),
    muteHttpExceptions: true
  });

  if (res.getResponseCode() < 200 || res.getResponseCode() >= 300) {
    throw new Error(
      'Failed to upsert APK release "' +
        payload.version_name +
        '" (HTTP ' +
        res.getResponseCode() +
        '): ' +
        res.getContentText()
    );
  }
}

/**
 * Web App endpoint (Deploy -> New deployment -> Web app -> Execute as: Me, Access: Anyone).
 * Protected by Script Property `ADMIN_UPLOAD_SECRET` (called only by Supabase Edge Function).
 * Initiates a Google Drive Resumable Upload session owned by the Gmail account so large PDFs
 * upload directly without Service Account storageQuotaExceeded errors.
 */
function doPost(e) {
  try {
    const props = PropertiesService.getScriptProperties();
    const expectedSecret = (props.getProperty('ADMIN_UPLOAD_SECRET') || '').trim();
    if (!expectedSecret) {
      return jsonResponse_({ error: 'ADMIN_UPLOAD_SECRET not configured in Script Properties' });
    }

    const body = JSON.parse((e && e.postData && e.postData.contents) || '{}');
    if (!body.secret || body.secret !== expectedSecret) {
      return jsonResponse_({ error: 'Unauthorized' });
    }

    const config = loadConfig_();
    const rootFolder = DriveApp.getFolderById(config.driveFolderId);
    let targetFolder = rootFolder;

    const sagaName = (body.series_name || '').trim();
    if (sagaName) {
      targetFolder = findOrCreateSubfolder_(rootFolder, sagaName);
    }

    const cleanFileName = ((body.file_name || 'Untitled.pdf').trim()).replace(/[\/\\]/g, '_');
    const finalName = /\.pdf$/i.test(cleanFileName) ? cleanFileName : cleanFileName + '.pdf';

    const initRes = UrlFetchApp.fetch(
      'https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable',
      {
        method: 'post',
        contentType: 'application/json; charset=UTF-8',
        headers: {
          Authorization: 'Bearer ' + ScriptApp.getOAuthToken(),
          'X-Upload-Content-Type': 'application/pdf'
        },
        payload: JSON.stringify({
          name: finalName,
          parents: [targetFolder.getId()],
          mimeType: 'application/pdf'
        }),
        muteHttpExceptions: true
      }
    );

    const code = initRes.getResponseCode();
    if (code < 200 || code >= 300) {
      return jsonResponse_({
        error: 'Drive resumable init failed (' + code + '): ' + initRes.getContentText()
      });
    }

    const headers = initRes.getAllHeaders();
    const uploadUrl = headers['Location'] || headers['location'];
    if (!uploadUrl) {
      return jsonResponse_({ error: 'Missing Location header from Google Drive' });
    }

    return jsonResponse_({
      upload_url: uploadUrl,
      file_name: finalName,
      folder_id: targetFolder.getId()
    });
  } catch (err) {
    return jsonResponse_({ error: String(err) });
  }
}

function findOrCreateSubfolder_(parentFolder, folderName) {
  const iter = parentFolder.getFolders();
  const targetLower = folderName.toLowerCase();
  while (iter.hasNext()) {
    const sub = iter.next();
    if (!sub.isTrashed() && sub.getName().trim().toLowerCase() === targetLower) {
      return sub;
    }
  }
  return parentFolder.createFolder(folderName);
}

function jsonResponse_(obj) {
  return ContentService.createTextOutput(JSON.stringify(obj)).setMimeType(
    ContentService.MimeType.JSON
  );
}

function deleteBooksByDriveIds_(driveIds, config) {
  let deleted = 0;
  for (let i = 0; i < driveIds.length; i += 50) {
    const chunk = driveIds.slice(i, i + 50);
    const inList = chunk.map(function (id) { return '"' + String(id).replace(/"/g, '') + '"'; }).join(',');
    const url = config.supabaseUrl + '/rest/v1/books?drive_file_id=in.(' + encodeURIComponent(inList) + ')';
    const res = UrlFetchApp.fetch(url, {
      method: 'delete',
      headers: buildSupabaseHeaders_(config.supabaseKey, {
        Prefer: 'return=minimal'
      }),
      muteHttpExceptions: true
    });
    if (res.getResponseCode() < 200 || res.getResponseCode() >= 300) {
      throw new Error('Failed to prune removed books (HTTP ' + res.getResponseCode() + '): ' + res.getContentText());
    }
    deleted += chunk.length;
  }
  return deleted;
}
