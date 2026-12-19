#!/usr/bin/env python3
"""Release the current Widgets commit using local Git and Maven credentials."""

import argparse
import json
import re
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

REPO = "kniazkov/widgets"
WORKFLOW = "release-check.yml"
CENTRAL = "https://repo.maven.apache.org/maven2/com/kniazkov"
DEPLOYMENTS = "https://central.sonatype.com/publishing/deployments"
COORDINATES = ("widgets", "widgets-modules", "widgets-core", "widgets-http",
               "widgets-db", "widgets-images")
NS = {"m": "http://maven.apache.org/POM/4.0.0"}


class ReleaseError(Exception):
    """Stop before the next release side effect."""


def output(*args):
    return subprocess.check_output(args, text=True, timeout=45).strip()


def run(*args):
    subprocess.run(args, check=True)


def validate_origin():
    allowed = {f"https://github.com/{REPO}", f"git@github.com:{REPO}",
               f"ssh://git@github.com/{REPO}"}
    urls = [
        *output("git", "remote", "get-url", "--all", "origin").splitlines(),
        *output("git", "remote", "get-url", "--push", "--all", "origin").splitlines(),
    ]
    if not urls or any(url.removesuffix(".git") not in allowed for url in urls):
        raise ReleaseError(f"origin must fetch and push to github.com/{REPO}.")


def require_clean_head(sha):
    if output("git", "status", "--porcelain", "--untracked-files=all"):
        raise ReleaseError("Working tree is not clean. Commit or remove local changes first.")
    if output("git", "rev-parse", "HEAD") != sha:
        raise ReleaseError("HEAD changed during the release. Nothing was uploaded.")


def check_maven_runtime(mvn):
    # IntelliJ's terminal can select a different Java than the project's SDK.
    banner = re.sub(r"\x1b\[[0-9;]*m", "", output(mvn, "-version"))
    version = re.search(r"^Apache Maven (\d+)\.(\d+)(?:\.|\s)", banner, re.MULTILINE)
    java = re.search(r"^Java version:\s*(\d+)\b", banner, re.MULTILINE)
    if not version or tuple(map(int, version.groups())) < (3, 9):
        raise ReleaseError("The release terminal must use Maven 3.9 or newer (mvn -version).")
    if not java or java.group(1) != "21":
        raise ReleaseError("Maven must run on Java 21. Check JAVA_HOME and mvn -version in this terminal.")


def version_and_policy():
    version = ET.parse("pom.xml").findtext("m:version", namespaces=NS)
    if not version or not re.fullmatch(r"(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)", version):
        raise ReleaseError("The root POM must use a fixed X.Y.Z release version.")
    plugins = ET.parse("modules/pom.xml").findall("m:build/m:plugins/m:plugin", NS)
    configs = [p.find("m:configuration", NS) for p in plugins
               if p.findtext("m:artifactId", namespaces=NS) == "central-publishing-maven-plugin"]
    if len(configs) != 1 or configs[0] is None:
        raise ReleaseError("The Central publishing plugin is not configured as expected.")
    config = configs[0]
    if (config.findtext("m:autoPublish", namespaces=NS) != "false"
            or config.findtext("m:waitUntil", namespaces=NS) != "validated"):
        raise ReleaseError("Expected manual Central publishing: autoPublish=false, waitUntil=validated.")
    return version


def remote_refs(*refs):
    return {ref: sha for sha, ref in
            (line.split() for line in output("git", "ls-remote", "origin", *refs).splitlines())}


def tag_state(tag, sha):
    ref = f"refs/tags/{tag}"
    refs = remote_refs("refs/heads/master", ref, ref + "^{}")
    # The peeled entry is advertised only for an annotated tag.
    if ref in refs and refs.get(ref + "^{}") != sha:
        raise ReleaseError(f"Remote {tag} is not an annotated tag for HEAD; never move it.")
    if ref not in refs and refs.get("refs/heads/master") != sha:
        raise ReleaseError("HEAD must equal origin/master before creating the release tag.")
    local = output("git", "tag", "--list", tag)
    if local and (output("git", "cat-file", "-t", ref) != "tag"
                  or output("git", "rev-parse", ref + "^{commit}") != sha):
        raise ReleaseError(f"Local {tag} is not an annotated tag for HEAD; never move it.")
    return ref, ref in refs, bool(local)


def check_unpublished(version):
    for artifact in COORDINATES:
        url = f"{CENTRAL}/{artifact}/{version}/{artifact}-{version}.pom"
        try:
            with urllib.request.urlopen(urllib.request.Request(url, method="HEAD"), timeout=12):
                raise ReleaseError(f"{artifact} {version} already exists in Maven Central.")
        except urllib.error.HTTPError as exc:
            if exc.code != 404:
                raise ReleaseError(f"Maven Central returned HTTP {exc.code}; cannot verify {url}.") from exc


def wait_for_candidate(tag, sha):
    deadline = time.monotonic() + 30 * 60
    while time.monotonic() < deadline:
        data = json.loads(output(
            "gh", "api", "--hostname", "github.com", "--method", "GET",
            f"repos/{REPO}/actions/workflows/{WORKFLOW}/runs",
            "-f", "event=push", "-f", f"head_sha={sha}", "-F", "per_page=100",
        ))
        exact = [r for r in data["workflow_runs"] if r["head_sha"] == sha
                 and r["head_branch"] == tag and r["event"] == "push"]
        if exact:
            latest = max(exact, key=lambda r: (r["created_at"], r["id"]))
            if latest["status"] == "completed":
                if latest["conclusion"] != "success":
                    raise ReleaseError(f"Release candidate ended with {latest['conclusion']}: "
                                       f"{latest['html_url']}. Re-run CI before retrying.")
                return
        time.sleep(10)
    raise ReleaseError("Timed out waiting for tag CI. No upload was attempted; re-run to resume.")


def release(check=False, retry_upload=False):
    validate_origin()
    sha = output("git", "rev-parse", "HEAD")
    require_clean_head(sha)
    version = version_and_policy()
    # A prior release attempt is tracked in Git metadata, shared across worktrees.
    marker = Path(output("git", "rev-parse", "--path-format=absolute", "--git-common-dir"))
    marker = marker / f"widgets-central-{version}.attempt"
    if marker.exists() and not retry_upload:
        raise ReleaseError(f"An upload was already attempted. Check {DEPLOYMENTS}; only if no "
                           "deployment exists or after discarding a failed deployment, use --retry-upload.")
    run("gh", "auth", "status", "--hostname", "github.com")
    mvn = shutil.which("mvn.cmd" if sys.platform == "win32" else "mvn")
    if not mvn or not shutil.which("gpg"):
        raise ReleaseError("Maven and GnuPG must be installed and available on PATH.")
    check_maven_runtime(mvn)
    tag = "v" + version
    tag_state(tag, sha)
    check_unpublished(version)
    print(f"Widgets {version}: {tag} → {sha}", flush=True)
    if check:
        print("Preflight OK. No tag, upload or publishing action performed.", flush=True)
        return
    lock = marker.with_suffix(".lock")
    try:
        lock.mkdir()
    except FileExistsError as exc:
        raise ReleaseError(f"Another release is running, or was interrupted: {lock.name}.") from exc
    try:
        apply_release(version, sha, tag, mvn, marker, retry_upload)
    finally:
        lock.rmdir()


def apply_release(version, sha, tag, mvn, marker, retry_upload):
    if marker.exists() and not retry_upload:
        raise ReleaseError(f"An upload was already attempted. Check {DEPLOYMENTS} before retrying.")
    require_clean_head(sha)
    ref, remote, local = tag_state(tag, sha)
    if not remote:
        if not local:
            run("git", "tag", "-a", tag, "-m", f"Widgets {version}", sha)
        # An explicit refspec, with no force, cannot overwrite a competing tag.
        run("git", "push", "origin", f"{ref}:{ref}")
    if not tag_state(tag, sha)[1]:
        raise ReleaseError("The annotated tag is not visible on origin.")
    print("Waiting for the exact Release candidate run for the tag…", flush=True)
    wait_for_candidate(tag, sha)
    require_clean_head(sha)
    if not tag_state(tag, sha)[1]:
        raise ReleaseError("The remote tag is no longer visible. Nothing was uploaded.")
    check_unpublished(version)
    if retry_upload:
        marker.unlink(missing_ok=True)
    try:
        with marker.open("x") as handle:
            handle.write(sha + "\n")
    except FileExistsError as exc:
        raise ReleaseError("Another upload was attempted. Check Central before retrying.") from exc
    # Keep the marker even if Maven fails or is interrupted: the upload may have reached Central.
    run(mvn, "-ntp", "clean", "deploy")
    print(f"Deployment validated. Open {DEPLOYMENTS} and click Publish.", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--check", action="store_true", help="preflight only; no tag and no upload")
    mode.add_argument("--retry-upload", action="store_true",
                      help="retry after verifying in Central that no deployment should be reused")
    args = parser.parse_args()
    try:
        release(args.check, args.retry_upload)
    except (ReleaseError, OSError, ValueError, ET.ParseError, subprocess.SubprocessError) as exc:
        print(f"Release stopped: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
