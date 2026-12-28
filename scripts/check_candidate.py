"""只读核对方便记账 2.5.0 本地构建、历史 schema 和可选验收证据。"""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET
from zipfile import BadZipFile, ZipFile


ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / "app/build"
APKS = BUILD / "outputs/apk"
DEBUG = APKS / "debug/app-debug.apk"
TEST = APKS / "androidTest/debug/app-debug-androidTest.apk"
UNSIGNED = APKS / "release/app-release-unsigned.apk"
PACKAGE = "com.example.fangbianjizhang"
DATABASE = PACKAGE + ".data.local.db.AppDatabase"
VERSION = ("14", "2.5.0")
# docs/v2.4.0-acceptance.md 记录的唯一发行证书，不读取签名密钥或本机调试密钥。
RELEASE_CERT = "58b44771ca0f4c203bacf978bd42338a6a0c6b431db87a01e55123ad71efab0b"
# v2.4.0 (87d8d38be000a6b508a3648249574e1d78de4911) 的 1..6.json，统一为 LF 后计算。
SCHEMAS = (
    "05b1abaa17f051731b2f3a23cfd749397355df274f369f0136e6d1d2c6573ff5",
    "76ce214ea7005d994ea7a55dc6ab9e7673da0c91a5ad63bd7471a94370c7877d",
    "2feb42f0c8792b5dfa51c08ea55f143d269bc0d3583351c982b788f1bf11a0c4",
    "5c30bc95ce23ec04a6575b66ee23eb9bf5fb80c0e57090c13341d18498c13fa4",
    "fe10bf96f09ae9da74cd257efb07a2bc4d4c7604f0facaf41cb2f602cd0ef88d",
    "59766d36241cd6fbe521baf4611653c264b1ad01973a05d90dcbdc6cb0201358",
)
APIS = ("26", "34", "35", "36.1")


def require(condition, message):
    if not condition:
        raise ValueError(message)


def reports():
    total = 0
    for path in sorted((BUILD / "test-results/testDebugUnitTest").glob("TEST-*.xml")):
        suite = ET.parse(path).getroot()
        tests = suite.findall("testcase")
        require(suite.tag == "testsuite" and len(tests) == int(suite.attrib["tests"]),
                f"{path.name} 的用例数量与报告不符")
        require(all(int(suite.attrib[key]) == 0 for key in ("errors", "failures", "skipped"))
                and not any(suite.findall(f".//{tag}") for tag in ("error", "failure", "skipped")),
                f"{path.name} 有失败、错误或跳过")
        total += len(tests)
    require(total > 0, "未找到非空的 testDebugUnitTest XML 报告")
    lint = ET.parse(BUILD / "reports/lint-results-debug.xml").getroot()
    require(lint.tag == "issues" and not lint.findall(".//issue"), "Lint 报告无效或仍有问题")
    print(f"PASS JVM {total} 项，Lint 0 项问题")


def schemas():
    directory = ROOT / "app/schemas" / DATABASE
    names = {f"{n}.json" for n in range(1, 7)}
    require({p.name for p in directory.glob("*.json")} == names, "Room 导出版本集合不是 1..6")
    with ZipFile(TEST) as apk:
        for n, expected in enumerate(SCHEMAS, 1):
            name = f"{n}.json"
            for label, raw in (("仓库", (directory / name).read_bytes()),
                               ("仪测 APK", apk.read(f"assets/{DATABASE}/{name}"))):
                digest = hashlib.sha256(raw.replace(b"\r\n", b"\n")).hexdigest()
                require(digest == expected, f"{label} 的 {name} 与 v2.4.0 不同")
    print("PASS 仓库和仪测 APK 的 Room 1..6 与 v2.4.0 相同")


def avd_report(path):
    raw = path.read_bytes()
    text = raw.decode("utf-16" if raw.startswith((b"\xff\xfe", b"\xfe\xff")) else "utf-8-sig")
    require(not re.search(r"FAILURES!!!|INSTRUMENTATION_(?:FAILED|ABORTED)|Process crashed|shortMsg=", text),
            f"{path.name} 中有仪测失败或中断")
    results = re.findall(r"(?m)^OK \((\d+) tests?\)\s*$", text)
    require(len(results) == 1 and int(results[0]) > 0, f"{path.name} 需要且只能有一轮非空成功结果")
    rows = re.findall(r"(?m)^([\w.$]+):[ \t]*(\.+)\s*$", text)
    required = {PACKAGE + suffix for suffix in (".data.UpgradeSnapshotTest", ".data.repository.AutoBackupTest",
                                                ".data.repository.BackupRestoreTest")}
    require(required <= {name for name, _ in rows}, f"{path.name} 缺少升级、自动备份或恢复测试记录")
    require(sum(len(dots) for _, dots in rows) == int(results[0]), f"{path.name} 的通过标记与总数不符")
    return int(results[0])


def build_tools(sdk):
    if sdk is None:
        default = os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT")
        sdk = Path(default) if default else Path(os.getenv("LOCALAPPDATA", "")) / "Android/Sdk"
    candidates = [d for d in (sdk / "build-tools").glob("*") if re.fullmatch(r"\d+\.\d+\.\d+", d.name)
                  and all((d / tool).is_file() for tool in ("aapt.exe", "zipalign.exe", "lib/apksigner.jar"))]
    require(candidates, "找不到完整的 Android Build Tools，请指定 --sdk <SDK 根目录>")
    return max(candidates, key=lambda d: tuple(map(int, d.name.split("."))))


def run(*args, unsigned=False):
    proc = subprocess.run(args, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=90)
    text = proc.stdout.decode("utf-8", errors="replace")
    if unsigned:
        require(proc.returncode == 1 and "ERROR: Missing META-INF/MANIFEST.MF" in text,
                "未能确认 R8 候选未签名，请检查打包和签名状态")
    else:
        require(proc.returncode == 0, f"{Path(args[0]).name} 检查失败：{text[:500]}")
    return text


def manifest(tools, apk, debug=False, test=False):
    aapt = tools / "aapt.exe"
    badging = run(aapt, "dump", "badging", apk)
    package = re.search(r"(?m)^package: name='([^']+)' versionCode='([^']*)' versionName='([^']*)'", badging)
    require(package and package[1] == PACKAGE + (".test" if test else ""), f"{apk.name} 包名错误")
    if test:
        tree = run(aapt, "dump", "xmltree", apk, "AndroidManifest.xml")
        require(re.findall(r'android:targetPackage\([^)]*\)="([^"]+)"', tree) == [PACKAGE]
                and '="androidx.test.runner.AndroidJUnitRunner"' in tree, "仪测目标包或 Runner 错误")
    else:
        require((package[2], package[3]) == VERSION, f"{apk.name} 版本不是 {VERSION[1]} ({VERSION[0]})")
    require("sdkVersion:'26'" in badging and "targetSdkVersion:'35'" in badging, f"{apk.name} SDK 配置错误")
    require(("application-debuggable" in badging.splitlines()) == debug, f"{apk.name} 调试标志错误")


def certificate(tools, apk, release=False, unsigned=False):
    java = Path(os.environ["JAVA_HOME"]) / "bin/java.exe" if os.getenv("JAVA_HOME") else shutil.which("java")
    require(java, "需要 Java，请配置 JAVA_HOME 或 PATH")
    report = run(java, "-jar", tools / "lib/apksigner.jar", "verify", "--verbose", "--print-certs", apk,
                 unsigned=unsigned)
    if unsigned:
        return None
    digests = re.findall(r"Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]{64})", report)
    require(len(digests) == 1 and "Number of signers: 1" in report.splitlines(), f"{apk.name} 不是唯一签名者")
    for scheme in ((2, 3) if release else (2,)):
        require(re.search(rf"Verified using v{scheme} scheme .*: true", report), f"{apk.name} 缺少有效 v{scheme} 签名")
    return digests[0].lower()


def entries(apk):
    with ZipFile(apk) as archive:
        names = archive.namelist()
        require(len(set(names)) == len(names), f"{apk.name} 有重复 ZIP 条目")
        if apk == UNSIGNED:
            # 不把签名损坏误当作未签名。v1 使用根 META-INF，v2/v3 块在中央目录之前。
            with apk.open("rb") as source:
                source.seek(archive.start_dir - 16)
                require(source.read(16) != b"APK Sig Block 42", "未签名候选含 APK 签名块")
            require(not any(signature_file(n) for n in names), "未签名候选含 JAR 签名文件")
            marker = re.search(rb'~~R8(\{[^\x00]+\})\x00', archive.read("classes.dex"))
            require(marker, "未找到 R8 编译标记")
            info = json.loads(marker[1])
            require(info["compilation-mode"] == "release" and info["r8-mode"] == "full" and info["min-api"] == 26,
                    "R8 模式或最低 API 错误")
            with (BUILD / "outputs/mapping/release/mapping.txt").open(encoding="utf-8") as f:
                header = f.read(4096).splitlines()
            require("# compiler: R8" in header and f"# pg_map_id: {info['pg-map-id']}" in header,
                    "R8 映射文件与候选 DEX 不匹配")
        return {name: hashlib.sha256(archive.read(name)).digest() for name in names}


def signature_file(name):
    return re.fullmatch(r"META-INF/(?:MANIFEST\.MF|[\w-]+\.(?:SF|RSA|DSA|EC))", name, re.I)


def apk_checks(tools, signed):
    manifest(tools, DEBUG, debug=True)
    manifest(tools, TEST, debug=True, test=True)
    cert = certificate(tools, DEBUG)
    require(cert != RELEASE_CERT and cert == certificate(tools, TEST), "Debug 和仪测签名不一致或误用发行证书")
    print(f"PASS Debug 与 AndroidTest 证书 SHA-256 {cert}")
    manifest(tools, UNSIGNED)
    certificate(tools, UNSIGNED, unsigned=True)
    run(tools / "zipalign.exe", "-c", "4", UNSIGNED)
    original = entries(UNSIGNED)
    print(f"PASS {PACKAGE} {VERSION[1]} ({VERSION[0]})，R8 未签名、不可调试、对齐，{len(original)} 个条目")
    if signed:
        manifest(tools, signed)
        require(certificate(tools, signed, release=True) == RELEASE_CERT, "发行签名证书错误")
        run(tools / "zipalign.exe", "-c", "4", signed)
        actual = entries(signed)
        require(all(actual.get(n) == digest for n, digest in original.items()), "签名包中原有条目缺失或内容不同")
        require(all(signature_file(n) for n in actual.keys() - original.keys()), "签名包新增非签名条目")
        print(f"PASS 发行证书 {RELEASE_CERT}，v2/v3 签名、对齐和全部原始条目")
    else:
        print("SKIP 未提供正式签名 APK")
    for apk in (DEBUG, TEST, UNSIGNED, signed):
        if apk:
            with apk.open("rb") as f:
                print(f"SHA-256 {hashlib.file_digest(f, 'sha256').hexdigest()}  {apk.name}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sdk", type=Path, help="Android SDK 根目录")
    parser.add_argument("--signed", type=Path, help="已签名发行 APK")
    parser.add_argument("--avd-logs", type=Path, nargs=4, metavar=("API26", "API34", "API35", "API36.1"),
                        help="按顺序传入四份 am instrument -w 原始输出")
    args = parser.parse_args()
    reports()
    schemas()
    if args.avd_logs:
        require(len({p.resolve() for p in args.avd_logs}) == 4, "四档 AVD 需要不同的日志文件")
        for api, path in zip(APIS, args.avd_logs):
            print(f"PASS API {api} 仪测 {avd_report(path)} 项 ({path.name})")
    else:
        print("SKIP 未提供四档 AVD 仪测日志")
    apk_checks(build_tools(args.sdk), args.signed)
    print("PASS 本次提供的本地候选材料核验通过")


if __name__ == "__main__":
    # PowerShell 重定向输出时也使用 UTF-8，便于留存中文验收日志。
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")
    try:
        main()
    except (OSError, ValueError, KeyError, BadZipFile, ET.ParseError, subprocess.SubprocessError) as error:
        print(f"FAIL {error}", file=sys.stderr)
        sys.exit(1)
