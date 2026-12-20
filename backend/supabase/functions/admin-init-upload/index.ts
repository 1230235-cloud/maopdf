/**
 * maopdf — Admin Resumable PDF Upload Initializer
 * Runtime: Supabase Edge Functions (Deno)
 *
 * Verifies that the authenticated caller is `jr.lister.2005@gmail.com`,
 * then requests a single-use Google Drive Resumable Upload URL from Apps Script.
 */

const ADMIN_EMAIL = "jr.lister.2005@gmail.com";

const CORS_HEADERS: Record<string, string> = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

Deno.serve(async (req: Request): Promise<Response> => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: CORS_HEADERS });
  }

  if (req.method !== "POST") {
    return jsonError("Method not allowed", 405);
  }

  try {
    const supabaseUrl = Deno.env.get("SUPABASE_URL")?.replace(/\/+$/, "");
    const supabaseAnonKey = Deno.env.get("SUPABASE_ANON_KEY");
    const webAppUrl = Deno.env.get("APPS_SCRIPT_WEBAPP_URL")?.trim();
    const uploadSecret = Deno.env.get("ADMIN_UPLOAD_SECRET")?.trim();

    if (!supabaseUrl || !supabaseAnonKey || !webAppUrl || !uploadSecret) {
      return jsonError(
        "Upload server not configured (set APPS_SCRIPT_WEBAPP_URL and ADMIN_UPLOAD_SECRET in Supabase Secrets)",
        500,
      );
    }

    const authHeader = req.headers.get("Authorization");
    if (!authHeader || !authHeader.toLowerCase().startsWith("bearer ")) {
      return jsonError("Missing Authorization header", 401);
    }

    const userRes = await fetch(`${supabaseUrl}/auth/v1/user`, {
      headers: {
        apikey: supabaseAnonKey,
        Authorization: authHeader,
      },
    });

    if (!userRes.ok) {
      return jsonError("Invalid or expired session", 401);
    }

    const user = (await userRes.json()) as { email?: string };
    if ((user.email || "").trim().toLowerCase() !== ADMIN_EMAIL) {
      return jsonError("Admin privileges required", 403);
    }

    const body = (await req.json().catch(() => null)) as {
      file_name?: string;
      series_name?: string | null;
    } | null;

    const fileName = (body?.file_name || "").trim();
    if (!fileName) {
      return jsonError("file_name is required", 400);
    }

    const gasRes = await fetch(webAppUrl, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        secret: uploadSecret,
        file_name: fileName,
        series_name: body?.series_name?.trim() || null,
      }),
      redirect: "follow",
    });

    const gasData = (await gasRes.json().catch(() => null)) as {
      upload_url?: string;
      file_name?: string;
      error?: string;
    } | null;

    if (!gasRes.ok || !gasData?.upload_url) {
      return jsonError(gasData?.error || "Failed to initialize Google Drive upload", 502);
    }

    return new Response(
      JSON.stringify({
        upload_url: gasData.upload_url,
        file_name: gasData.file_name || fileName,
      }),
      {
        status: 200,
        headers: { ...CORS_HEADERS, "Content-Type": "application/json" },
      },
    );
  } catch (err) {
    console.error("Unhandled error in admin-init-upload:", err);
    return jsonError("Internal server error", 500);
  }
});

function jsonError(message: string, status: number): Response {
  return new Response(JSON.stringify({ error: message }), {
    status,
    headers: { ...CORS_HEADERS, "Content-Type": "application/json" },
  });
}
