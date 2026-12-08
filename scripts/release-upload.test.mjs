import assert from "node:assert/strict";
import { createServer } from "node:http";
import { mkdtemp, writeFile, rm, readFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { spawn } from "node:child_process";
import { test } from "node:test";

const script = fileURLToPath(
  new URL("../.github/scripts/upload-release-assets.mjs", import.meta.url),
);
const run = (env, files) =>
  new Promise((resolve, reject) => {
    const child = spawn(process.execPath, [script, ...files], {
      env: { ...process.env, ...env },
    });
    let output = "";
    child.stdout.on("data", (data) => {
      output += data;
    });
    child.stderr.on("data", (data) => {
      output += data;
    });
    child.on("error", reject);
    child.on("close", (code) => resolve({ code, output }));
  });

for (const scenario of [
  "success",
  "401",
  "413",
  "500",
  "disconnect",
  "mixed",
  "invalid-object",
  "invalid-json",
]) {
  test("local attachment service: " + scenario, async () => {
    const dir = await mkdtemp(join(tmpdir(), "release-upload-test-"));
    const files = [join(dir, "first.apk"), join(dir, "second.apk")];
    await Promise.all(files.map((file) => writeFile(file, "fake APK")));
    let completed = 0;
    const server = createServer((req, res) => {
      req.resume();
      req.on("end", () => {
        const first = req.headers["x-upload-filename"] === "first.apk";
        const reply = () => {
          completed++;
          if (scenario === "disconnect") {
            req.socket.destroy();
            return;
          }
          res.statusCode =
            scenario === "mixed"
              ? first
                ? 401
                : 201
              : /^\d+$/.test(scenario)
                ? Number(scenario)
                : 201;
          res.end(
            scenario === "invalid-json"
              ? "not JSON"
              : JSON.stringify(
                  scenario === "invalid-object"
                    ? { message: "accepted?" }
                    : {
                        id: first ? 1 : 2,
                        name: first ? "first.apk" : "second.apk",
                        browser_download_url:
                          "https://example.invalid/file.apk",
                      },
                ),
          );
        };
        // 第一个立即失败，第二个延迟成功，验证父进程没有提前退出。
        if (scenario === "mixed" && !first) setTimeout(reply, 250);
        else reply();
      });
    });
    await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
    try {
      const result = await run(
        {
          RELEASE_UPLOAD_URL: `http://127.0.0.1:${server.address().port}/attach_files`,
          GITEE_TOKEN: "fake-local-token",
        },
        files,
      );
      assert.equal(completed, 2, result.output);
      assert.equal(result.code, scenario === "success" ? 0 : 1, result.output);
      assert.equal(
        result.output.includes("所有APK上传完成"),
        scenario === "success",
        result.output,
      );
      if (scenario !== "success") assert.match(result.output, /first\.apk/);
      if (scenario === "mixed")
        assert.match(result.output, /second\.apk: attachment/);
    } finally {
      await new Promise((resolve) => server.close(resolve));
      await rm(dir, { recursive: true, force: true });
    }
  });
}

function assertUploaderPrerequisites(text) {
  const jobs = text.split(/^  [\w-]+:\s*$/m).slice(1);
  let callers = 0;
  for (const job of jobs) {
    const uploadAt = job.indexOf("node .github/scripts/upload-release-assets.mjs");
    if (uploadAt < 0) continue;
    callers++;
    const beforeUpload = job.slice(0, uploadAt);
    assert.match(beforeUpload, /uses: actions\/checkout@v\d+/, "uploader job needs its own checkout");
    assert.match(beforeUpload, /uses: actions\/setup-node@v\d+\s+with:\s+node-version: 20/, "uploader job needs Node 20 before invoking the script");
  }
  assert.ok(callers > 0, "workflow must exercise the shared uploader");
}

test("uploader prerequisite regression rejects checkout or Node present only in another job", () => {
  const otherJob = "  build:\n    steps:\n      - uses: actions/checkout@v5\n      - uses: actions/setup-node@v5\n        with:\n          node-version: 20\n";
  const caller = "  gitee:\n    steps:\n      - run: node .github/scripts/upload-release-assets.mjs all_apks/*.apk\n";
  assert.throws(() => assertUploaderPrerequisites(otherJob + caller), /own checkout/);
  assert.throws(() => assertUploaderPrerequisites(otherJob + caller.replace("    steps:", "    steps:\n      - uses: actions/checkout@v5")), /Node 20/);
});

test("both workflows use checked shared uploader without hiding failures", async () => {
  for (const workflow of ["test.yml", "release.yml"]) {
    const text = await readFile(
      new URL("../.github/workflows/" + workflow, import.meta.url),
      "utf8",
    );
    assert.match(text, /node \.github\/scripts\/upload-release-assets\.mjs/);
    assertUploaderPrerequisites(text);
    const uploadLine = text
      .split("\n")
      .find((line) =>
        line.includes("node .github/scripts/upload-release-assets.mjs"),
      );
    assert.ok(uploadLine.includes("RELEASE_UPLOAD_URL="));
    assert.equal(uploadLine.includes("continue-on-error: true"), false);
    assert.equal(text.includes("PIDS=()"), false);
    assert.equal(text.includes("wait $PID"), false);
  }
});
