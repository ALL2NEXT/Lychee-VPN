export function corsHeaders(): Record<string, string> {
  return {
    "access-control-allow-origin": "*",
    "access-control-allow-methods": "GET,POST,PUT,PATCH,DELETE,OPTIONS",
    "access-control-allow-headers": "Content-Type, Authorization",
  };
}

export const responseErrors = new WeakMap<Response, string>();

export function json(value: unknown, status = 200): Response {
  const response = new Response(JSON.stringify(value), {
    status,
    headers: {
      ...corsHeaders(),
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store",
    },
  });
  if (value && typeof value === "object" && "error" in value && typeof value.error === "string") {
    responseErrors.set(response, value.error);
  }
  return response;
}
