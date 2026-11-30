import adminDocument from "../layout/document.html";
import { adminPanels } from "./panels.ts";
import { adminStyles } from "./styles.ts";
import adminScript from "../../.wrangler/admin-ui.bundle.client.js";

export function adminHtml(basePath: string): string {
  return adminDocument
    .replace("<!-- __ADMIN_PANELS__ -->", () => adminPanels)
    .replace("/* __ADMIN_STYLES__ */", () => adminStyles)
    .replace("/* __ADMIN_SCRIPT__ */", () => adminScript)
    .replaceAll("__ADMIN_BASE_PATH__", () => basePath);
}
