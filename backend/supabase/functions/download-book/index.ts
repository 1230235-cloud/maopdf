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

    // 2. Extract and validate book_id (PDF), cover_book_id (Page 1 cover), or release_id (APK update)
    const target = await extractDownloadTarget(req);
    if (!target || !UUID_REGEX.test(target.id)) {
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
): Promise<{ kind: "book" | "release" | "cover"; id: string } | null> {
  const url = new URL(req.url);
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
