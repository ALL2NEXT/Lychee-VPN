import { plainObject } from "../../shared/values.ts";

// JSON fields remain unknown until the existing domain validators accept them.
export type JsonObject = Record<string, unknown>;

export async function readJsonObject(request: Request): Promise<JsonObject> {
  const value = await request.json<unknown>();
  return plainObject(value) ? value : {};
}
