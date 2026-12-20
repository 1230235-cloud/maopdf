/**
 * Interactive Bookshelf PDF Reader — Secure Google Drive PDF Proxy
 * Runtime: Supabase Edge Functions (Deno)
 *
 * Automatically provided by Supabase runtime:
 *   - SUPABASE_URL
 *   - SUPABASE_ANON_KEY
 *
 * Required custom secret (Edge Functions -> Secrets):
 *   - GOOGLE_SERVICE_ACCOUNT_JSON : Full JSON content of the Google Service Account key
 *                                   (supports raw JSON or base64-encoded JSON)
 */

interface ServiceAccountCredentials {
  client_email: string;
  private_key: string;
  token_uri?: string;
}

interface BookRecord {
  id: string;
  drive_file_id: string;
  file_name: string;
  file_size_bytes: number | null;
}

const UUID_REGEX =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;

const DEFAULT_DRIVE_FOLDER_ID = "1IUmWcciYOLpWvs6cIvE-sjXNmxAAFVqQ";

const SPINE_PALETTES = [
  { texture: "leather", base_color_hex: "#4A1C1C", foil_color_hex: "#D4AF37", band_style: "classic_ribbed" },
  { texture: "leather", base_color_hex: "#1B3B2B", foil_color_hex: "#E5C158", band_style: "classic_ribbed" },
  { texture: "leather", base_color_hex: "#1C2A44", foil_color_hex: "#D8DEE9", band_style: "double_rule" },
  { texture: "leather", base_color_hex: "#3E2723", foil_color_hex: "#E0C097", band_style: "classic_ribbed" },
  { texture: "linen", base_color_hex: "#2F3E46", foil_color_hex: "#F4F1DE", band_style: "minimal" },
  { texture: "linen", base_color_hex: "#5C4033", foil_color_hex: "#F2CC8F", band_style: "double_rule" },
  { texture: "linen", base_color_hex: "#3D405B", foil_color_hex: "#F4F1DE", band_style: "minimal" },
  { texture: "aged_paper", base_color_hex: "#6B4F3A", foil_color_hex: "#F5E6CA", band_style: "vintage_frame" },
];

const CORS_HEADERS: Record<string, string> = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type, range",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
};

// In-memory token cache across warm invocations (expires 60s before actual expiry)
let cachedDriveToken: { accessToken: string; expiresAtMs: number } | null = null;

Deno.serve(async (req: Request): Promise<Response> => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: CORS_HEADERS });
  }

  try {
    const supabaseUrl = Deno.env.get("SUPABASE_URL")?.replace(/\/+$/, "");
    const supabaseAnonKey = Deno.env.get("SUPABASE_ANON_KEY");
    const rawServiceAccount = Deno.env.get("GOOGLE_SERVICE_ACCOUNT_JSON");

    if (!supabaseUrl || !supabaseAnonKey || !rawServiceAccount) {
      return jsonError("Server configuration incomplete", 500);
    }

    // 1. Authenticate the caller's Supabase session
    const authHeader = req.headers.get("Authorization");
    if (!authHeader || !authHeader.toLowerCase().startsWith("bearer ")) {
      return jsonError("Missing or invalid Authorization header", 401);
    }

    const userRes = await fetch(`${supabaseUrl}/auth/v1/user`, {
      headers: {
        apikey: supabaseAnonKey,
        Authorization: authHeader,
      },
    });

    if (!userRes.ok) {
      return jsonError("Invalid or expired user session", 401);
    }

    // 2. Extract and validate action (sync_drive) or file target (book_id, cover_book_id, release_id)
    const target = await extractDownloadTarget(req);
    if (!target) {
      return jsonError("Valid action, book_id, cover_book_id, or release_id is required", 400);
    }

    if (target.kind === "sync_drive") {
      const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")?.trim();
      if (!serviceRoleKey) {
        return jsonError("SUPABASE_SERVICE_ROLE_KEY is unavailable", 500);
      }
      const folderId = normalizeDriveFolderId(
        Deno.env.get("DRIVE_FOLDER_ID") || DEFAULT_DRIVE_FOLDER_ID,
      );
      const serviceAccount = parseServiceAccount(rawServiceAccount);
      const driveAccessToken = await getGoogleDriveAccessToken(serviceAccount);
      const summary = await syncDriveFolderDirect(
        folderId,
        driveAccessToken,
        supabaseUrl,
        serviceRoleKey,
      );
      return new Response(JSON.stringify({ ok: true, ...summary }), {
        status: 200,
        headers: { ...CORS_HEADERS, "Content-Type": "application/json" },
      });
    }

    if (!UUID_REGEX.test(target.id)) {
      return jsonError("Valid book_id, cover_book_id, or release_id UUID is required", 400);
    }

    // 3. Look up the catalog or release record via PostgREST under caller's RLS context
    const tableName = target.kind === "release" ? "app_releases" : "books";
    const mimeType =
      target.kind === "release"
        ? "application/vnd.android.package-archive"
        : "application/pdf";

    const lookupRes = await fetch(
      `${supabaseUrl}/rest/v1/${tableName}?id=eq.${encodeURIComponent(target.id)}&select=id,drive_file_id,file_name,file_size_bytes`,
      {
        headers: {
          apikey: supabaseAnonKey,
          Authorization: authHeader,
          Accept: "application/json",
        },
      },
    );

    if (!lookupRes.ok) {
      return jsonError(`Failed to query ${tableName}`, 502);
    }

    const records = (await lookupRes.json()) as BookRecord[];
    if (!Array.isArray(records) || records.length === 0) {
      return jsonError("Requested file record not found", 404);
    }

    const item = records[0];

    // 4. Obtain short-lived Google Drive read-only OAuth2 token via Service Account
    const serviceAccount = parseServiceAccount(rawServiceAccount);
    const driveAccessToken = await getGoogleDriveAccessToken(serviceAccount);

    // 4b. If a PDF cover thumbnail was requested, proxy Google Drive's rendered Page 1 thumbnail
    if (target.kind === "cover") {
      const metaUrl =
        `https://www.googleapis.com/drive/v3/files/${encodeURIComponent(item.drive_file_id)}?fields=thumbnailLink&supportsAllDrives=true`;
      const metaRes = await fetch(metaUrl, {
        headers: { Authorization: `Bearer ${driveAccessToken}` },
      });
      if (!metaRes.ok) {
        return jsonError("Unable to retrieve cover metadata from storage", 502);
      }

      const metaData = (await metaRes.json()) as { thumbnailLink?: string };
      if (!metaData.thumbnailLink) {
        return jsonError("PDF cover thumbnail is not ready yet", 404);
      }

      const highResThumbUrl = metaData.thumbnailLink.replace(/=s\d+$/, "=s600");
      let thumbRes = await fetch(highResThumbUrl);
      if (!thumbRes.ok) {
        thumbRes = await fetch(highResThumbUrl, {
          headers: { Authorization: `Bearer ${driveAccessToken}` },
        });
      }
      if (!thumbRes.ok || !thumbRes.body) {
        return jsonError("Unable to fetch PDF cover thumbnail", 404);
      }

      const thumbHeaders = new Headers(CORS_HEADERS);
      thumbHeaders.set("Content-Type", thumbRes.headers.get("Content-Type") || "image/png");
      thumbHeaders.set("Cache-Control", "public, max-age=86400");

      return new Response(thumbRes.body, {
        status: 200,
        headers: thumbHeaders,
      });
    }

    // 5. Stream the binary directly from Google Drive (supports HTTP Range resume)
    const driveHeaders: Record<string, string> = {
      Authorization: `Bearer ${driveAccessToken}`,
    };
    const rangeHeader = req.headers.get("Range");
    if (rangeHeader) {
      driveHeaders["Range"] = rangeHeader;
    }

    const driveUrl =
      `https://www.googleapis.com/drive/v3/files/${encodeURIComponent(item.drive_file_id)}?alt=media&supportsAllDrives=true`;

    const driveRes = await fetch(driveUrl, { headers: driveHeaders });
    if (!driveRes.ok || !driveRes.body) {
      const detail = await driveRes.text().catch(() => "");
      console.error(`Google Drive download failed (${driveRes.status}): ${detail}`);
      return jsonError("Unable to retrieve file from storage", 502);
    }

    const safeFileName = item.file_name.replace(/["\\\r\n]/g, "_");
    const responseHeaders = new Headers(CORS_HEADERS);
    responseHeaders.set("Content-Type", mimeType);
    responseHeaders.set("Content-Disposition", `attachment; filename="${safeFileName}"`);
    responseHeaders.set("Accept-Ranges", "bytes");

    const contentLength = driveRes.headers.get("Content-Length");
    if (contentLength) {
      responseHeaders.set("Content-Length", contentLength);
    }
    const contentRange = driveRes.headers.get("Content-Range");
    if (contentRange) {
      responseHeaders.set("Content-Range", contentRange);
    }

    return new Response(driveRes.body, {
      status: driveRes.status,
      headers: responseHeaders,
    });
  } catch (err) {
    console.error("Unhandled error in download-book:", err);
    return jsonError("Internal server error", 500);
  }
});

async function extractDownloadTarget(
  req: Request,
): Promise<{ kind: "book" | "release" | "cover" | "sync_drive"; id: string } | null> {
  const url = new URL(req.url);
  const queryAction = url.searchParams.get("action")?.trim().toLowerCase();
  if (queryAction === "sync_drive") {
    return { kind: "sync_drive", id: "" };
  }

  const queryBookId = url.searchParams.get("book_id");
  if (queryBookId) {
    return { kind: "book", id: queryBookId.trim() };
  }

  const queryCoverBookId = url.searchParams.get("cover_book_id");
  if (queryCoverBookId) {
    return { kind: "cover", id: queryCoverBookId.trim() };
  }

  const queryReleaseId = url.searchParams.get("release_id");
  if (queryReleaseId) {
    return { kind: "release", id: queryReleaseId.trim() };
  }

  if (req.method === "POST") {
    const body = await req.json().catch(() => null);
    if (body && typeof body.action === "string" && body.action.trim().toLowerCase() === "sync_drive") {
      return { kind: "sync_drive", id: "" };
    }
    if (body && typeof body.book_id === "string") {
      return { kind: "book", id: body.book_id.trim() };
    }
    if (body && typeof body.cover_book_id === "string") {
      return { kind: "cover", id: body.cover_book_id.trim() };
    }
    if (body && typeof body.release_id === "string") {
      return { kind: "release", id: body.release_id.trim() };
    }
  }

  return null;
}

interface DriveItem {
  id: string;
  name: string;
  mimeType: string;
  size?: string;
  shortcutDetails?: { targetId?: string; targetMimeType?: string };
}

interface ExistingBookRow {
  drive_file_id: string;
  file_name: string;
  series_name: string | null;
  series_index: number | null;
  manual_override: boolean | null;
}

async function syncDriveFolderDirect(
  rootFolderId: string,
  driveAccessToken: string,
  supabaseUrl: string,
  serviceRoleKey: string,
): Promise<{ scanned: number; ingested: number; moved_saga: number; removed: number }> {
  const discovered: Array<{ id: string; name: string; size: number | null; seriesName: string | null }> = [];
  const visitedFolders = new Set<string>();

  await collectDrivePdfsRecursive(rootFolderId, null, 0, driveAccessToken, visitedFolders, discovered);

  const serviceHeaders: Record<string, string> = {
    apikey: serviceRoleKey,
    Accept: "application/json",
    "Content-Type": "application/json",
  };
  if (serviceRoleKey.startsWith("eyJ")) {
    serviceHeaders["Authorization"] = `Bearer ${serviceRoleKey}`;
  }

  const existingRes = await fetch(
    `${supabaseUrl}/rest/v1/books?select=drive_file_id,file_name,series_name,series_index,manual_override&limit=2000`,
    { headers: serviceHeaders },
  );
  if (!existingRes.ok) {
    throw new Error(`Failed to fetch existing catalog (${existingRes.status})`);
  }

  const existingRows = (await existingRes.json()) as ExistingBookRow[];
  const existingByDriveId = new Map<string, ExistingBookRow>();
  for (const row of existingRows) {
    existingByDriveId.set(row.drive_file_id, row);
  }

  let ingested = 0;
  let movedSaga = 0;
  const toIngest: Array<{
    entry: { id: string; name: string; size: number | null; seriesName: string | null };
    parsed: { title: string; author: string; seriesIndex: number | null };
    existing?: ExistingBookRow;
  }> = [];

  for (const entry of discovered) {
    const parsed = parseBookFileName(entry.name);
    const detectedSeriesName = entry.seriesName;
    const detectedSeriesIndex = parsed.seriesIndex;
    const existing = existingByDriveId.get(entry.id);

    if (existing) {
      const sameFile = existing.file_name === entry.name;
      if (existing.manual_override && sameFile) {
        continue;
      }

      const existingIdx = existing.series_index === null ? null : Number(existing.series_index);
      const sameSeries =
        (existing.series_name || null) === detectedSeriesName && existingIdx === detectedSeriesIndex;

      if (sameFile && sameSeries) {
        continue;
      }

      if (sameFile && !existing.manual_override && !sameSeries) {
        const patchRes = await fetch(
          `${supabaseUrl}/rest/v1/books?drive_file_id=eq.${encodeURIComponent(entry.id)}`,
          {
            method: "PATCH",
            headers: { ...serviceHeaders, Prefer: "return=minimal" },
            body: JSON.stringify({
              series_name: detectedSeriesName,
              series_index: detectedSeriesName ? detectedSeriesIndex : null,
            }),
          },
        );
        if (patchRes.ok) {
          movedSaga++;
        }
        continue;
      }
    }

    toIngest.push({ entry, parsed, existing });
  }

  // Upsert newly discovered or renamed PDFs (fast bounded enrichment for up to 5 books at once)
  const shouldEnrich = toIngest.length <= 5;
  const payloads = await Promise.all(
    toIngest.map(async ({ entry, parsed, existing }) => {
      const enriched = shouldEnrich ? await quickEnrichMetadata(parsed.title, parsed.author) : null;
      const finalSeriesName =
        existing && existing.manual_override ? existing.series_name : entry.seriesName;
      const finalSeriesIndex =
        existing && existing.manual_override ? existing.series_index : parsed.seriesIndex;

      return {
        drive_file_id: entry.id,
        file_name: entry.name,
        title: parsed.title || enriched?.title || "Untitled Book",
        author: parsed.author || enriched?.author || "Unknown Author",
        synopsis: enriched?.synopsis || null,
        genre: enriched?.genre || "General",
        published_year: enriched?.publishedYear || null,
        page_count: enriched?.pageCount || null,
        cover_url: null,
        file_size_bytes: entry.size,
        spine_style: generateSpineStyle(entry.id),
        series_name: finalSeriesName,
        series_index: finalSeriesName ? finalSeriesIndex : null,
        metadata_source: enriched ? "google_books" : "filename",
        needs_review: !enriched,
      };
    }),
  );

  if (payloads.length > 0) {
    const upsertRes = await fetch(
      `${supabaseUrl}/rest/v1/books?on_conflict=drive_file_id`,
      {
        method: "POST",
        headers: { ...serviceHeaders, Prefer: "resolution=merge-duplicates,return=minimal" },
        body: JSON.stringify(payloads),
      },
    );
    if (!upsertRes.ok) {
      const errText = await upsertRes.text().catch(() => "");
      throw new Error(`Failed to upsert synced books (${upsertRes.status}): ${errText}`);
    }
    ingested = payloads.length;
  }

  // Prune books that were removed or trashed from Google Drive
  const discoveredIds = new Set(discovered.map((d) => d.id));
  const removedDriveIds = existingRows
    .filter((row) => !discoveredIds.has(row.drive_file_id))
    .map((row) => row.drive_file_id);

  let removed = 0;
  for (let i = 0; i < removedDriveIds.length; i += 50) {
    const chunk = removedDriveIds.slice(i, i + 50);
    const inList = chunk.map((id) => `"${id.replace(/"/g, "")}"`).join(",");
    const delRes = await fetch(
      `${supabaseUrl}/rest/v1/books?drive_file_id=in.(${encodeURIComponent(inList)})`,
      {
        method: "DELETE",
        headers: { ...serviceHeaders, Prefer: "return=minimal" },
      },
    );
    if (!delRes.ok) {
      const errText = await delRes.text().catch(() => "");
      throw new Error(`Failed to prune deleted books (${delRes.status}): ${errText}`);
    }
    removed += chunk.length;
  }

  return {
    scanned: discovered.length,
    ingested,
    moved_saga: movedSaga,
    removed,
  };
}

async function collectDrivePdfsRecursive(
  folderId: string,
  currentSeriesName: string | null,
  depth: number,
  driveAccessToken: string,
  visitedFolders: Set<string>,
  out: Array<{ id: string; name: string; size: number | null; seriesName: string | null }>,
): Promise<void> {
  if (depth > 5 || visitedFolders.has(folderId)) return;
  visitedFolders.add(folderId);

  let pageToken: string | undefined;
  const subFolders: Array<{ id: string; name: string }> = [];

  do {
    const params = new URLSearchParams({
      q: `'${folderId}' in parents and trashed = false`,
      fields: "nextPageToken,files(id,name,mimeType,size,shortcutDetails(targetId,targetMimeType))",
      pageSize: "200",
      supportsAllDrives: "true",
      includeItemsFromAllDrives: "true",
    });
    if (pageToken) {
      params.set("pageToken", pageToken);
    }

    const res = await fetch(`https://www.googleapis.com/drive/v3/files?${params.toString()}`, {
      headers: { Authorization: `Bearer ${driveAccessToken}` },
    });
    if (!res.ok) {
      const detail = await res.text().catch(() => "");
      throw new Error(`Google Drive list failed (${res.status}): ${detail}`);
    }

    const data = (await res.json()) as { nextPageToken?: string; files?: DriveItem[] };
    const items = data.files || [];

    for (const item of items) {
      if (item.mimeType === "application/vnd.google-apps.folder") {
        const trimmed = item.name.trim();
        const lower = trimmed.toLowerCase();
        if (lower === "_updates" || lower === "_apk" || lower === "updates") {
          continue;
        }
        subFolders.push({ id: item.id, name: trimmed });
        continue;
      }

      let fileId = item.id;
      let mime = item.mimeType;
      if (mime === "application/vnd.google-apps.shortcut" && item.shortcutDetails?.targetId) {
        fileId = item.shortcutDetails.targetId;
        mime = item.shortcutDetails.targetMimeType || mime;
      }

      const isPdf =
        mime === "application/pdf" ||
        mime === "application/x-pdf" ||
        /\.pdf$/i.test(item.name);

      if (isPdf) {
        const parsedSize = item.size ? Number(item.size) : null;
        out.push({
          id: fileId,
          name: item.name,
          size: parsedSize && Number.isFinite(parsedSize) ? parsedSize : null,
          seriesName: currentSeriesName,
        });
      }
    }

    pageToken = data.nextPageToken;
  } while (pageToken);

  for (const sub of subFolders) {
    await collectDrivePdfsRecursive(
      sub.id,
      sub.name || currentSeriesName,
      depth + 1,
      driveAccessToken,
      visitedFolders,
      out,
    );
  }
}

async function quickEnrichMetadata(
  title: string,
  author: string,
): Promise<{
  title?: string;
  author?: string;
  synopsis?: string | null;
  genre?: string;
  publishedYear?: number | null;
  pageCount?: number | null;
} | null> {
  try {
    let query = `intitle:${title}`;
    if (author) {
      query += `+inauthor:${author}`;
    }
    const url = `https://www.googleapis.com/books/v1/volumes?q=${encodeURIComponent(query)}&maxResults=1`;
    const res = await fetch(url, { signal: AbortSignal.timeout(2000) });
    if (!res.ok) return null;
    const data = (await res.json()) as {
      items?: Array<{
        volumeInfo?: {
          title?: string;
          authors?: string[];
          description?: string;
          categories?: string[];
          publishedDate?: string;
          pageCount?: number;
        };
      }>;
    };
    const info = data.items?.[0]?.volumeInfo;
    if (!info) return null;
    const yearMatch = (info.publishedDate || "").match(/\b(\d{4})\b/);
    return {
      title: info.title,
      author: Array.isArray(info.authors) && info.authors.length > 0 ? info.authors.join(", ") : undefined,
      synopsis: info.description ? info.description.replace(/<[^>]*>/g, " ").replace(/\s+/g, " ").trim() : null,
      genre: Array.isArray(info.categories) && info.categories.length > 0 ? info.categories[0] : "General",
      publishedYear: yearMatch ? parseInt(yearMatch[1], 10) : null,
      pageCount: info.pageCount && info.pageCount > 0 ? info.pageCount : null,
    };
  } catch {
    return null;
  }
}

function normalizeDriveFolderId(rawInput: string): string {
  const cleaned = rawInput.trim();
  const folderMatch = cleaned.match(/\/folders\/([a-zA-Z0-9_-]+)/);
  if (folderMatch) return folderMatch[1];
  return cleaned.split("?")[0].split("#")[0].replace(/\/+$/, "");
}

function parseBookFileName(fileName: string): { title: string; author: string; seriesIndex: number | null } {
  const withoutExt = fileName.replace(/\.pdf$/i, "").replace(/_/g, " ").replace(/\s+/g, " ").trim();
  const leadCheck = extractLeadingVolume(withoutExt);
  const workingText = leadCheck.index !== null ? leadCheck.rest : withoutExt;
  let seriesIndex = leadCheck.index;

  const parts = workingText.split(/\s+[-–—]\s+/);
  if (parts.length >= 2) {
    const title = parts[0].trim();
    let author = parts.slice(1).join(" - ").trim();
    if (seriesIndex === null) {
      const authorVol = extractLeadingVolume(author);
      if (authorVol.index !== null) {
        seriesIndex = authorVol.index;
        author = authorVol.rest;
      }
    }
    return { title: title || "Untitled Book", author, seriesIndex };
  }

  return { title: workingText || "Untitled Book", author: "", seriesIndex };
}

function extractLeadingVolume(text: string): { index: number | null; rest: string } {
  const trimmed = text.trim();
  const explicitTag = trimmed.match(
    /^(?:#|vol\.?|volume|tomo|libro|book)\s*(\d{1,3}(?:\.\d{1,2})?)\s*(?:[.)\-–—:]+\s*|\s+)(.+)$/i,
  );
  if (explicitTag) {
    return { index: parseFloat(explicitTag[1]), rest: explicitTag[2].trim() };
  }
  const numericPrefix = trimmed.match(/^\[?(\d{1,2}(?:\.\d{1,2})?)\]?\s*[.):\-–—]+\s*(.+)$/);
  if (numericPrefix) {
    return { index: parseFloat(numericPrefix[1]), rest: numericPrefix[2].trim() };
  }
  return { index: null, rest: trimmed };
}

function generateSpineStyle(seed: string) {
  let hash = 0;
  for (let i = 0; i < seed.length; i++) {
    hash = ((hash << 5) - hash + seed.charCodeAt(i)) | 0;
  }
  const palette = SPINE_PALETTES[Math.abs(hash) % SPINE_PALETTES.length];
  const heightStep = (Math.abs(hash >> 4) % 9) * 0.015;
  return {
    texture: palette.texture,
    base_color_hex: palette.base_color_hex,
    foil_color_hex: palette.foil_color_hex,
    band_style: palette.band_style,
    height_ratio: Number((0.92 + heightStep).toFixed(3)),
  };
}

function parseServiceAccount(raw: string): ServiceAccountCredentials {
  const trimmed = raw.trim();
  const jsonText = trimmed.startsWith("{") ? trimmed : atob(trimmed);
  const parsed = JSON.parse(jsonText) as ServiceAccountCredentials;

  if (!parsed.client_email || !parsed.private_key) {
    throw new Error("GOOGLE_SERVICE_ACCOUNT_JSON missing client_email or private_key");
  }

  return {
    client_email: parsed.client_email,
    private_key: parsed.private_key.replace(/\\n/g, "\n"),
    token_uri: parsed.token_uri || "https://oauth2.googleapis.com/token",
  };
}

async function getGoogleDriveAccessToken(creds: ServiceAccountCredentials): Promise<string> {
  const nowMs = Date.now();
  if (cachedDriveToken && cachedDriveToken.expiresAtMs - 60_000 > nowMs) {
    return cachedDriveToken.accessToken;
  }

  const nowSec = Math.floor(nowMs / 1000);
  const tokenUri = creds.token_uri || "https://oauth2.googleapis.com/token";

  const headerB64 = base64UrlEncodeString(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const payloadB64 = base64UrlEncodeString(
    JSON.stringify({
      iss: creds.client_email,
      scope: "https://www.googleapis.com/auth/drive.readonly",
      aud: tokenUri,
      iat: nowSec,
      exp: nowSec + 3600,
    }),
  );

  const signingInput = `${headerB64}.${payloadB64}`;
  const cryptoKey = await importPkcs8PrivateKey(creds.private_key);
  const signatureBuffer = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    cryptoKey,
    new TextEncoder().encode(signingInput),
  );

  const assertion = `${signingInput}.${base64UrlEncodeBytes(new Uint8Array(signatureBuffer))}`;

  const tokenRes = await fetch(tokenUri, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }),
  });

  if (!tokenRes.ok) {
    const errText = await tokenRes.text().catch(() => "");
    throw new Error(`Google OAuth token exchange failed (${tokenRes.status}): ${errText}`);
  }

  const tokenData = (await tokenRes.json()) as { access_token: string; expires_in?: number };
  const expiresInSec = tokenData.expires_in ?? 3600;

  cachedDriveToken = {
    accessToken: tokenData.access_token,
    expiresAtMs: nowMs + expiresInSec * 1000,
  };

  return tokenData.access_token;
}

async function importPkcs8PrivateKey(pem: string): Promise<CryptoKey> {
  const pemContents = pem
    .replace(/-----BEGIN PRIVATE KEY-----/g, "")
    .replace(/-----END PRIVATE KEY-----/g, "")
    .replace(/\s+/g, "");

  const binaryString = atob(pemContents);
  const bytes = new Uint8Array(binaryString.length);
  for (let i = 0; i < binaryString.length; i++) {
    bytes[i] = binaryString.charCodeAt(i);
  }

  return await crypto.subtle.importKey(
    "pkcs8",
    bytes.buffer,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
}

function base64UrlEncodeString(input: string): string {
  return base64UrlEncodeBytes(new TextEncoder().encode(input));
}

function base64UrlEncodeBytes(bytes: Uint8Array): string {
  let binary = "";
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function jsonError(message: string, status: number): Response {
  return new Response(JSON.stringify({ error: message }), {
    status,
    headers: {
      ...CORS_HEADERS,
      "Content-Type": "application/json",
    },
  });
}
