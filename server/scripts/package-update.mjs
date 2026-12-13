import { execFileSync } from "node:child_process";
import { createHash } from "node:crypto";
import { mkdir, readFile, writeFile } from "node:fs/promises";
import { join } from "node:path";

const [apk, aapt2, expectedCode, output = "updates-assets"] = process.argv.slice(2);
if (!apk || !aapt2 || !/^[1-9]\d*$/.test(expectedCode ?? "")) {
  throw new Error("Usage: node scripts/package-update.mjs APK AAPT2 EXPECTED_VERSION_CODE [OUTPUT]");
}
const packageLine = execFileSync(aapt2, ["dump", "badging", apk], { encoding: "utf8" })
  .split(/\r?\n/).find(line => line.startsWith("package:"));
const packageName = /\bname='([^']+)'/.exec(packageLine ?? "")?.[1];
const versionCode = /\bversionCode='([^']+)'/.exec(packageLine ?? "")?.[1];
const versionName = /\bversionName='([^']+)'/.exec(packageLine ?? "")?.[1];
if (packageName !== "in.rupeeraid.mobile" || versionCode !== expectedCode
    || !/^\d+(?:\.\d+){0,3}$/.test(versionName ?? "")) {
  throw new Error("The APK package name or version does not match the requested update.");
}
const bytes = await readFile(apk);
if (!bytes.length || bytes.length > 25 * 1024 * 1024) throw new Error("APK exceeds the Cloudflare asset size limit.");
await mkdir(output, { recursive: true });
await writeFile(join(output, `rupeeraid-${versionCode}.apk`), bytes);
await writeFile(join(output, "latest.json"), JSON.stringify({
  packageName, versionName, versionCode: Number(versionCode),
  size: bytes.length, sha256: createHash("sha256").update(bytes).digest("hex"),
}, null, 2) + "\n");
await writeFile(join(output, "_headers"),
  "/latest.json\n  Cache-Control: no-store\n/rupeeraid-*.apk\n  Cache-Control: public, max-age=300\n  Content-Type: application/vnd.android.package-archive\n");
