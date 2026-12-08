#!/usr/bin/env node
import { readFile } from "node:fs/promises";

const endpoint = process.env.RELEASE_UPLOAD_URL;
const token = process.env.GITEE_TOKEN;
if (!endpoint || !token || process.argv.length < 3) {
  console.error(
    "Usage: RELEASE_UPLOAD_URL=... GITEE_TOKEN=... node upload-release-assets.mjs <apk...>",
  );
  process.exit(2);
}

async function upload(file) {
  try {
    const bytes = await readFile(file);
    const form = new FormData();
    form.append("file", new Blob([bytes]), file.split(/[\\/]/).at(-1));
    const response = await fetch(endpoint, {
      method: "POST",
      headers: {
        Authorization: `token ${token}`,
        "X-Upload-Filename": file.split(/[\\/]/).at(-1),
      },
      body: form,
      signal: AbortSignal.timeout(600_000),
    });
    const text = await response.text();
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    let attachment;
    try {
      attachment = JSON.parse(text);
    } catch {
      throw new Error("response is not valid JSON");
    }
    if (
      attachment === null ||
      typeof attachment !== "object" ||
      Array.isArray(attachment) ||
      attachment.id == null ||
      !attachment.name ||
      !attachment.browser_download_url
    ) {
      throw new Error(
        "response is missing attachment id, name, or browser_download_url",
      );
    }
    console.log(`✅ ${file}: attachment ${attachment.id} (${attachment.name})`);
    return { file, ok: true };
  } catch (error) {
    console.error(`❌ ${file}: ${error.message}`);
    return { file, ok: false };
  }
}

const results = await Promise.all(process.argv.slice(2).map(upload));
const failures = results.filter(({ ok }) => !ok).map(({ file }) => file);
if (failures.length) {
  console.error(`附件上传失败: ${failures.join(", ")}`);
  process.exitCode = 1;
} else {
  console.log("✅ 所有APK上传完成");
}
