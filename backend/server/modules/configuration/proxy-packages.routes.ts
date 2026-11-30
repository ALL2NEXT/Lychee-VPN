import type { Env } from "../../infrastructure/runtime/env.ts";
import { corsHeaders, json } from "../../infrastructure/http/responses.ts";
import { readProxyAppList } from "./upstream/proxy-app-list.ts";

export async function handleProxyAppList(env: Env) {
  const result = await readProxyAppList(env);
  if (result.error) return json(result, 502);
  return new Response(result.content, {
    headers: {
      ...corsHeaders(),
      "content-type": "text/plain; charset=utf-8",
      "cache-control": "public, max-age=300, s-maxage=900",
    },
  });
}
