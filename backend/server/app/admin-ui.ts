import { adminHtml } from "../../admin-ui/app/render.ts";

export function renderAdminPage(basePath: string) {
  return new Response(adminHtml(basePath), {
    headers: {
      "content-type": "text/html; charset=utf-8",
      "cache-control": "no-store, no-cache, must-revalidate",
    },
  });
}
