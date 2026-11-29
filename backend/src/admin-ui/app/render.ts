import adminDocument from "../layout/document.html";
import { adminPanels } from "../layout/panels.ts";
import { adminStyles } from "../styles/index.ts";
import { adminScript } from "./scripts.ts";

export function adminHtml(basePath: string): string {
  return adminDocument
    .replace("<!-- __ADMIN_PANELS__ -->", () => adminPanels)
    .replace("/* __ADMIN_STYLES__ */", () => adminStyles)
    .replace("/* __ADMIN_SCRIPT__ */", () => adminScript)
    .replaceAll("__ADMIN_BASE_PATH__", () => basePath);
}
