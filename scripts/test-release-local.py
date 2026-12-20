#!/usr/bin/env python3
"""Exercise the local release flow without GitHub, Central or credentials."""

import importlib.util
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

SPEC = importlib.util.spec_from_file_location("release_local", Path(__file__).with_name("release-local.py"))
release = importlib.util.module_from_spec(SPEC)
sys.dont_write_bytecode = True
SPEC.loader.exec_module(release)

SHA = "1" * 40
OTHER = "2" * 40
TAG = "v1.2.3"
REF = "refs/tags/" + TAG


class ReleaseLocalTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.gitdir = Path(temp.name)
        self.remote = {"refs/heads/master": SHA}
        self.local = ""
        self.dirty = ""
        self.maven_banner = "\x1b[1mApache Maven 3.9.9\x1b[m\nJava version: 21.0.5, vendor: Eclipse"
        self.commands = []
        self.call_data = []
        self.marker = self.gitdir / "widgets-central-1.2.3.attempt"

        def output(*args):
            self.commands.append(args)
            if args[:2] == ("git", "ls-remote"):
                return "\n".join(f"{sha}\t{ref}" for ref, sha in self.remote.items())
            if args[:3] == ("git", "status", "--porcelain"):
                return self.dirty
            if args[:2] == ("git", "remote"):
                return "https://github.com/kniazkov/widgets.git"
            if args == ("git", "rev-parse", "HEAD"):
                return SHA
            if args[:2] == ("git", "rev-parse") and "--git-common-dir" in args:
                return str(self.gitdir)
            if args[:3] == ("git", "cat-file", "-t"):
                return "tag"
            if args == ("git", "rev-parse", REF + "^{commit}"):
                return SHA
            if args[:3] == ("git", "tag", "--list"):
                return self.local
            if args[0] in {"mvn", "mvn.cmd"} and args[1:] == ("-version",):
                return self.maven_banner
            if args[:2] == ("gh", "api"):
                return json.dumps({"workflow_runs": self.call_data.pop(0)})
            raise AssertionError(args)

        def run(*args):
            self.commands.append(args)
            if args[:3] == ("git", "tag", "-a"):
                self.local = TAG
            if args[:3] == ("git", "push", "origin"):
                self.remote[REF] = OTHER
                self.remote[REF + "^{}"] = SHA

        for patch in [
            mock.patch.object(release, "output", side_effect=output),
            mock.patch.object(release, "run", side_effect=run),
            mock.patch.object(release.shutil, "which", side_effect=lambda name: name),
            mock.patch.object(release, "version_and_policy", return_value="1.2.3"),
            mock.patch.object(release, "check_unpublished"),
            mock.patch.object(release.time, "sleep"),
        ]:
            patch.start()
            self.addCleanup(patch.stop)

    def job(self, *, tag=TAG, sha=SHA, event="push", status="completed", conclusion="success"):
        return {"head_sha": sha, "head_branch": tag, "event": event, "status": status,
                "conclusion": conclusion, "id": 12, "created_at": "2026-01-01T00:00:00Z",
                "html_url": "https://github.com/kniazkov/widgets/actions/runs/12"}

    def writes(self):
        return [args for args in self.commands
                if args[:3] == ("git", "tag", "-a") or args[:2] == ("git", "push")
                or args[-2:] == ("clean", "deploy")]

    def test_read_only_preflight(self):
        release.release(check=True)
        self.assertEqual([], self.writes())
        self.assertFalse(self.marker.exists())

    def test_wrong_maven_or_java_stops_before_tag(self):
        self.maven_banner = "Apache Maven 3.8.8\nJava version: 21.0.5"
        with self.assertRaisesRegex(release.ReleaseError, "Maven 3.9"):
            release.release()
        self.maven_banner = "Apache Maven 3.9.9\nJava version: 17.0.9"
        with self.assertRaisesRegex(release.ReleaseError, "Java 21"):
            release.release()
        self.assertEqual([], self.writes())

    def test_git_ci_and_maven_in_order(self):
        self.call_data = [[self.job(tag="master"), self.job(sha=OTHER),
                           self.job(event="pull_request")],
                          [self.job(status="in_progress")],
                          [self.job()]]
        release.release()
        self.assertEqual(3, len(self.writes()))
        self.assertEqual(("git", "tag", "-a"), self.writes()[0][:3])
        self.assertEqual(("git", "push", "origin", f"{REF}:{REF}"), self.writes()[1])
        self.assertEqual(("clean", "deploy"), self.writes()[2][-2:])
        polls = [i for i, args in enumerate(self.commands) if args[:2] == ("gh", "api")]
        self.assertEqual(3, len(polls))
        self.assertLess(self.commands.index(self.writes()[1]), polls[0])
        self.assertLess(polls[-1], self.commands.index(self.writes()[2]))
        self.assertEqual(SHA, self.marker.read_text().strip())

    def test_already_tagged_resume_even_after_master_advances(self):
        self.remote = {"refs/heads/master": OTHER, REF: OTHER, REF + "^{}": SHA}
        self.call_data = [[self.job()]]
        release.release()
        self.assertEqual(1, len(self.writes()))
        self.assertEqual(("clean", "deploy"), self.writes()[0][-2:])

    def test_wrong_or_lightweight_tag_never_moves(self):
        for peeled in (OTHER, None):
            self.remote[REF] = SHA
            if peeled:
                self.remote[REF + "^{}"] = peeled
            else:
                self.remote.pop(REF + "^{}", None)
            with self.assertRaisesRegex(release.ReleaseError, "never move"):
                release.release()
        self.assertEqual([], self.writes())

    def test_unmerged_and_dirty_never_tag(self):
        self.remote["refs/heads/master"] = OTHER
        with self.assertRaisesRegex(release.ReleaseError, "origin/master"):
            release.release()
        self.dirty = " M script"
        with self.assertRaisesRegex(release.ReleaseError, "not clean"):
            release.release()
        self.assertEqual([], self.writes())

    def test_failed_ci_prevents_upload(self):
        self.call_data = [[self.job(conclusion="failure")]]
        with self.assertRaisesRegex(release.ReleaseError, "candidate ended with failure"):
            release.release()
        self.assertEqual(2, len(self.writes()))
        self.assertFalse(self.marker.exists())

    def test_existing_attempt_requires_explicit_retry(self):
        self.marker.write_text(SHA)
        with self.assertRaisesRegex(release.ReleaseError, "--retry-upload"):
            release.release()
        self.assertEqual([], self.writes())
        self.remote.update({REF: OTHER, REF + "^{}": SHA})
        self.call_data = [[self.job()]]
        release.release(retry_upload=True)
        self.assertEqual(1, len(self.writes()))
        self.assertTrue(self.marker.exists())

    def test_failed_deploy_keeps_marker(self):
        runner = release.run.side_effect

        def fail_maven(*args):
            runner(*args)
            if args[-2:] == ("clean", "deploy"):
                raise subprocess.CalledProcessError(1, args)

        release.run.side_effect = fail_maven
        self.call_data = [[self.job()]]
        with self.assertRaises(subprocess.CalledProcessError):
            release.release()
        self.assertTrue(self.marker.exists())
        self.assertFalse(self.marker.with_suffix(".lock").exists())

    def test_active_lock_prevents_tag_or_upload(self):
        self.marker.with_suffix(".lock").mkdir()
        with self.assertRaisesRegex(release.ReleaseError, "Another release"):
            release.release()
        self.assertEqual([], self.writes())


if __name__ == "__main__":
    unittest.main()
