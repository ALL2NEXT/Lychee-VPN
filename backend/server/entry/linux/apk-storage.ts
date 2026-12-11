import { randomUUID } from "node:crypto";
import { open, mkdir, readdir, lstat, realpath, stat, statfs, copyFile, link, unlink, writeFile, chmod, readFile } from "node:fs/promises";
import { join, resolve, sep } from "node:path";
import type { ManagedApkStorage, ManagedApkStorageStatus, StoredApkObject } from "../../infrastructure/storage/managed-apk.ts";
import { APK_MAX_UPLOAD_BYTES, APK_MIN_UPLOAD_BYTES, APK_UPLOAD_PART_BYTES } from "../../infrastructure/storage/managed-apk.ts";
import { APK_FILENAME } from "../../shared/apk-branding.ts";

interface UploadState {
  id: string;
  expectedSize: number;
  writtenBytes: number;
  nextPart: number;
  path: string;
  closed: boolean;
  busy: boolean;
}

export function createLinuxApkStorage(configuredDirectory: string): ManagedApkStorage {
  const root = resolve(configuredDirectory);
  const uploadDirectory = join(root, ".uploads");
  const uploads = new Map<string, UploadState>();
  let uploadQueue = Promise.resolve();
  let uploadDirectoryReady = false;
  const ensureUploadDirectory = async () => {
    await mkdir(root, { recursive: true, mode: 0o2750 });
    await mkdir(uploadDirectory, { recursive: true, mode: 0o700 });
    const [rootReal, directoryReal, info] = await Promise.all([
      realpath(root), realpath(uploadDirectory), lstat(uploadDirectory),
    ]);
    if (!info.isDirectory() || info.isSymbolicLink() ||
        (directoryReal !== rootReal && !directoryReal.startsWith(`${rootReal}${sep}`))) {
      throw new Error("apk_storage_path_rejected");
    }
    await chmod(uploadDirectory, 0o700);
    if (!uploadDirectoryReady) {
      for (const item of await readdir(uploadDirectory, { withFileTypes: true })) {
        const orphan = /^[0-9a-f-]{36}\.part$/.test(item.name) ? item.name.slice(0, -5) : "";
        if (orphan && !uploads.has(orphan)) await unlink(join(uploadDirectory, item.name)).catch(() => undefined);
      }
      uploadDirectoryReady = true;
    }
  };
  const keyPath = (key: string) => {
    if (!/^v(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\/[a-zA-Z0-9][a-zA-Z0-9._-]*\.apk$/.test(key) || !key.endsWith(`/${APK_FILENAME}`)) {
      throw new Error("invalid_apk_object_key");
    }
    return join(root, key.replaceAll("/", sep));
  };
  const checkedDirectory = async (version: string) => {
    if (!/^((0|[1-9]\d*)\.){2}(0|[1-9]\d*)$/.test(version)) throw new Error("invalid_latest_app_version");
    const directory = join(root, `v${version}`);
    await mkdir(directory, { recursive: true, mode: 0o2750 });
    const [rootReal, directoryReal, info] = await Promise.all([realpath(root), realpath(directory), lstat(directory)]);
    if (info.isSymbolicLink() || (directoryReal !== rootReal && !directoryReal.startsWith(`${rootReal}${sep}`))) {
      throw new Error("apk_storage_path_rejected");
    }
    await chmod(directory, 0o2750);
    return directory;
  };
  const listObjects = async (): Promise<StoredApkObject[]> => {
    await mkdir(root, { recursive: true, mode: 0o2750 });
    const rootReal = await realpath(root);
    const objects: StoredApkObject[] = [];
    for (const versionDirectory of await readdir(root, { withFileTypes: true })) {
      if (!versionDirectory.isDirectory() || !/^v(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)$/.test(versionDirectory.name)) continue;
      const directory = join(root, versionDirectory.name);
      const directoryInfo = await lstat(directory);
      const directoryReal = await realpath(directory);
      if (directoryInfo.isSymbolicLink() || !directoryReal.startsWith(`${rootReal}${sep}`)) continue;
      const file = join(directory, APK_FILENAME);
      try {
        const info = await lstat(file);
        if (!info.isFile() || info.isSymbolicLink()) continue;
        objects.push({
          key: `${versionDirectory.name}/${APK_FILENAME}`,
          size: info.size,
          uploadedAt: info.mtime.toISOString(),
          etag: `${info.ino}:${info.size}:${info.mtimeMs}`,
        });
      } catch (error) {
        if ((error as NodeJS.ErrnoException).code !== "ENOENT") throw error;
      }
    }
    return objects.sort((a, b) => b.uploadedAt.localeCompare(a.uploadedAt));
  };
  const stateFor = (session: string) => {
    const state = uploads.get(session);
    if (!state) throw new Error("apk_upload_session_expired");
    return state;
  };
  const stagePath = (key: string) => {
    const id = key.startsWith("apk-stage:") ? key.slice("apk-stage:".length) : "";
    if (!/^[0-9a-f-]{36}$/.test(id)) throw new Error("invalid_apk_upload_session");
    const state = stateFor(id);
    return state;
  };
  const checkedStagingFile = async (key: string) => {
    await ensureUploadDirectory();
    const state = stagePath(key);
    const [info, directoryReal, fileReal] = await Promise.all([
      lstat(state.path), realpath(uploadDirectory), realpath(state.path),
    ]);
    if (!info.isFile() || info.isSymbolicLink() || !fileReal.startsWith(`${directoryReal}${sep}`)) {
      throw new Error("apk_storage_path_rejected");
    }
    return { state, info };
  };
  const checkedObjectFile = async (key: string) => {
    const path = keyPath(key);
    const directory = join(root, key.split("/")[0]);
    const [rootReal, directoryReal, directoryInfo, fileInfo] = await Promise.all([
      realpath(root), realpath(directory), lstat(directory), lstat(path),
    ]);
    if (!directoryInfo.isDirectory() || directoryInfo.isSymbolicLink() ||
        !directoryReal.startsWith(`${rootReal}${sep}`) || !fileInfo.isFile() || fileInfo.isSymbolicLink()) {
      throw new Error("apk_storage_path_rejected");
    }
    return { path, info: fileInfo };
  };
  return {
    backend: "filesystem",
    async getStatus(): Promise<ManagedApkStorageStatus> {
      try {
        await ensureUploadDirectory();
        await mkdir(root, { recursive: true, mode: 0o2750 });
        const [objects, disk, info] = await Promise.all([listObjects(), statfs(root), stat(root)]);
        return {
          backend: "filesystem", status: "connected", uploadAvailable: true,
          fileCount: objects.length, usedBytes: objects.reduce((sum, object) => sum + object.size, 0),
          availableBytes: Number(disk.bavail) * Number(disk.bsize), message: "",
        };
      } catch {
        return {
          backend: "filesystem", status: "unavailable", uploadAvailable: false,
          fileCount: 0, usedBytes: 0, availableBytes: null, message: "apk_storage_unavailable",
        };
      }
    },
    listObjects,
    async readRange(key, offset, length) {
      const staging = key.startsWith("apk-stage:");
      let path: string;
      let fileSize: number;
      if (staging) {
        const checked = await checkedStagingFile(key);
        path = checked.state.path;
        fileSize = checked.info.size;
      } else {
        const checked = await checkedObjectFile(key);
        path = checked.path;
        fileSize = checked.info.size;
      }
      if (!Number.isSafeInteger(offset) || !Number.isSafeInteger(length) || offset < 0 || length < 0 || offset + length > fileSize) {
        throw new Error("apk_storage_range_invalid");
      }
      const file = await open(path, "r");
      try {
        const bytes = new Uint8Array(length);
        const { bytesRead } = await file.read(bytes, 0, length, offset);
        if (bytesRead !== length) throw new Error("apk_storage_range_incomplete");
        return bytes;
      } finally { await file.close(); }
    },
    async readChecksum(key) {
      const { path: file } = await checkedObjectFile(key);
      try {
        const info = await lstat(`${file}.sha256`);
        if (!info.isFile() || info.isSymbolicLink() || info.size > 1024) throw new Error("apk_checksum_invalid");
        return await readFile(`${file}.sha256`, "utf8");
      } catch (error) {
        if ((error as NodeJS.ErrnoException).code === "ENOENT") return null;
        throw error;
      }
    },
    async beginUpload(expectedSize) {
      let releaseQueue: () => void = () => undefined;
      const previous = uploadQueue;
      uploadQueue = new Promise<void>((resolveQueue) => { releaseQueue = resolveQueue; });
      await previous;
      try {
        if (!Number.isSafeInteger(expectedSize) || expectedSize < APK_MIN_UPLOAD_BYTES || expectedSize > APK_MAX_UPLOAD_BYTES) {
          throw new Error("apk_upload_size_invalid");
        }
        await ensureUploadDirectory();
        const disk = await statfs(root);
        const availableBytes = Number(disk.bavail) * Number(disk.bsize);
        const reservedBytes = [...uploads.values()].reduce((sum, upload) => sum + upload.expectedSize - upload.writtenBytes, 0);
        if (availableBytes < expectedSize + reservedBytes) throw new Error("apk_storage_space_insufficient");
        const id = randomUUID();
        const path = join(uploadDirectory, `${id}.part`);
        const file = await open(path, "wx", 0o600);
        await file.close();
        uploads.set(id, { id, expectedSize, writtenBytes: 0, nextPart: 1, path, closed: true, busy: false });
        return id;
      } finally { releaseQueue(); }
    },
    async uploadPart(session, partNumber, bytes) {
      const state = stateFor(session);
      if (state.busy || !Number.isInteger(partNumber) || partNumber !== state.nextPart || bytes.length < 1 || bytes.length > APK_UPLOAD_PART_BYTES ||
          state.writtenBytes + bytes.length > state.expectedSize ||
          (state.writtenBytes + bytes.length < state.expectedSize && bytes.length !== APK_UPLOAD_PART_BYTES)) {
        throw new Error("apk_upload_part_invalid");
      }
      state.busy = true;
      try {
        const file = await open(state.path, "r+");
        try {
          let written = 0;
          while (written < bytes.length) {
            const result = await file.write(bytes, written, bytes.length - written, state.writtenBytes + written);
            if (result.bytesWritten < 1) throw new Error("apk_upload_write_failed");
            written += result.bytesWritten;
          }
        } finally { await file.close(); }
        state.writtenBytes += bytes.length;
        state.nextPart += 1;
        return `${partNumber}:${bytes.length}`;
      } finally { state.busy = false; }
    },
    async finishUpload(session, parts) {
      const state = stateFor(session);
      if (state.busy || state.writtenBytes !== state.expectedSize || parts.length !== state.nextPart - 1 ||
          parts.some((part, index) => part.partNumber !== index + 1 || part.etag !== `${part.partNumber}:${Math.min(APK_UPLOAD_PART_BYTES, state.expectedSize - index * APK_UPLOAD_PART_BYTES)}`)) {
        throw new Error("apk_upload_incomplete");
      }
      return { stagingKey: `apk-stage:${state.id}`, size: state.expectedSize };
    },
    async abortUpload(session) {
      const state = uploads.get(session);
      if (!state) return;
      if (state.busy) throw new Error("apk_upload_in_progress");
      uploads.delete(session);
      await unlink(state.path).catch(() => undefined);
    },
    async deleteStaging(stagingKey) {
      const state = stagePath(stagingKey);
      uploads.delete(state.id);
      await unlink(state.path).catch(() => undefined);
    },
    async commitUpload(stagingKey, version, expectedSize, sha256) {
      const { state } = await checkedStagingFile(stagingKey);
      if (!state.closed || state.expectedSize !== expectedSize || state.writtenBytes !== expectedSize) {
        throw new Error("apk_upload_incomplete");
      }
      const directory = await checkedDirectory(version);
      const target = join(directory, APK_FILENAME);
      const checksum = join(directory, `${APK_FILENAME}.sha256`);
      const apkTemp = join(directory, `.${state.id}.apk.tmp`);
      const checksumTemp = join(directory, `.sha256-${state.id}.tmp`);
      await writeFile(checksumTemp, `${sha256}  ${APK_FILENAME}\n`, { flag: "wx", mode: 0o600 });
      let linkedApk = false;
      try {
        await copyFile(state.path, apkTemp);
        await chmod(apkTemp, 0o640);
        await link(apkTemp, target);
        linkedApk = true;
        await chmod(checksumTemp, 0o640);
        await link(checksumTemp, checksum);
        await unlink(state.path);
        uploads.delete(state.id);
      } catch (error) {
        if (linkedApk) await unlink(target).catch(() => undefined);
        throw (error as NodeJS.ErrnoException).code === "EEXIST"
          ? new Error("apk_version_already_exists", { cause: error })
          : error;
      } finally {
        await unlink(apkTemp).catch(() => undefined);
        await unlink(checksumTemp).catch(() => undefined);
      }
    },
    async deleteObject(key) {
      const { path: file } = await checkedObjectFile(key);
      await unlink(file);
      await unlink(`${file}.sha256`).catch((error: unknown) => {
        if ((error as NodeJS.ErrnoException).code !== "ENOENT") throw error;
      });
    },
    async hasObject(key, expectedSize) {
      try {
        const { info } = await checkedObjectFile(key);
        return expectedSize === undefined || info.size === expectedSize;
      } catch (error) {
        if ((error as NodeJS.ErrnoException).code === "ENOENT") return false;
        throw error;
      }
    },
  };
}
