/*
 * Cloudflare Worker deployment entry.
 *
 * Keep this file stable for existing deployment commands. Implementation is
 * composed from the application in ./server.
 */
export { default } from "./server/entry/worker/index.ts";
