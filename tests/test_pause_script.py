#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-or-later
"""Run the real pause script against fake ps/fd data. Never signal real processes.

Requires Python 3 and Bash. Scratch files default to ~/.cache/neo-backup;
set TMPDIR to choose another disposable cache directory.
"""
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[1]
SCRIPT = Path(os.environ.get(
    "PAUSE_SCRIPT", ROOT / "src/main/assets/files/plugin/pause.internal_sh"
))

MOCK = r'''#!/usr/bin/env python3
import json, os, pathlib, subprocess, sys
args = sys.argv[1:]
name = pathlib.Path(sys.argv[0]).name
if name in ("pm", "am"):
    command = name
else:
    command, *args = args
rows = json.loads(os.environ["FAKE_ROWS"])
if command == "ps":
    columns = args[args.index("-o") + 1].split(",")
    if "-u" in args:
        rows = [r for r in rows if str(r["UID"]) == args[args.index("-u") + 1]]
    if "-p" in args:
        pids = args[args.index("-p") + 1:]
        rows = [r for r in rows if str(r["PID"]) in pids]
    print(" ".join(columns))
    for row in rows:
        print(" ".join(str(row[c]) for c in columns))
elif command == "ls":
    for pid, target in json.loads(os.environ["FAKE_FDS"]):
        print(f"lr-x------ 1 root root 64 Jan 1 00:00 /proc/{pid}/fd/3 -> {target}")
elif command in ("kill", "pm", "am"):
    with open(os.environ["FAKE_LOG"], "a") as log:
        log.write(json.dumps([command, *args]) + "\n")
    if command == "kill" and os.environ.get("FAIL_PID") in args:
        sys.exit(1)
elif command == "sleep":
    pass
elif command in ("tail", "grep", "cut", "sort"):
    sys.exit(subprocess.run([command, *args]).returncode)
else:
    raise SystemExit(f"Unmocked operation: {command} {args}")
'''


def process(user, app_id, pid, name="com.example.test"):
    if app_id >= 90_000:
        user_name = f"u{user}_i{app_id - 90_000}"
    elif app_id >= 10_000:
        user_name = f"u{user}_a{app_id - 10_000}"
    else:
        user_name = "system" if user == 0 else f"u{user}_system"
    return {"UID": user * 100_000 + app_id, "USER": user_name, "PID": pid, "NAME": name}


class PauseScriptTests(unittest.TestCase):
    def setUp(self):
        if not shutil.which("bash"):
            self.skipTest("Bash is required")
        cache = Path(os.environ.get("TMPDIR", Path.home() / ".cache/neo-backup"))
        cache.mkdir(parents=True, exist_ok=True)
        self.tmp = tempfile.TemporaryDirectory(prefix="pause-test-", dir=cache)
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.log = self.root / "commands.jsonl"
        self.util = self.root / "fakeutil"
        for name in ("fakeutil", "pm", "am"):
            path = self.root / name
            path.write_text(MOCK)
            path.chmod(0o755)
        self.rows = []
        for user, pid in ((0, 100), (900, 900), (901, 1000)):
            self.rows.extend([
                process(user, 10_334, pid + 1),
                process(user, 10_334, pid + 2, "com.example.test:remote"),
                process(user, 10_335, pid + 3, "com.example.reader"),
                process(user, 90_000, pid + 4, "com.example.isolated"),
                process(user, 1_000, pid + 5, "system_server"),
                process(user, 10_222, pid + 6, "android.process.media"),
                process(user, 10_223, pid + 7, "com.android.externalstorage"),
            ])
        self.rows.append({"UID": "bad-uid", "USER": "?", "PID": 9999, "NAME": "unknown"})
        self.fds = [
            (r["PID"], f'/data/media/0/Android/media/com.example.test/file-{r["PID"]}')
            for r in self.rows
        ]

    def run_script(self, action, user, pids=(), flags=(), fail_pid=""):
        env = os.environ.copy()
        env.update({
            "PATH": f"{self.root}{os.pathsep}{env['PATH']}",
            "FAKE_ROWS": json.dumps(self.rows),
            "FAKE_FDS": json.dumps(self.fds),
            "FAKE_LOG": str(self.log),
            "FAIL_PID": fail_pid,
        })
        self.log.write_text("")
        uid = int(user) * 100_000 + 10_334 if str(user).isdecimal() else 10_334
        result = subprocess.run(
            ["bash", str(SCRIPT), action, str(user), str(self.util), *flags,
             "com.example.test", str(uid), *map(str, pids)],
            env=env, text=True, capture_output=True, timeout=15,
        )
        calls = [json.loads(line) for line in self.log.read_text().splitlines()]
        return result, calls

    def test_pause_signals_only_apps_in_the_selected_profile(self):
        for user, first_pid in ((0, 101), (900, 901), (901, 1001)):
            with self.subTest(user=user):
                result, calls = self.run_script("pre-backup", user)
                self.assertEqual(result.returncode, 0, result.stderr)
                expected = [str(p) for p in range(first_pid, first_pid + 4)]
                self.assertEqual(result.stdout.split(), expected)
                self.assertEqual(calls, [["kill", "-STOP", p] for p in expected])

    def test_profile_matching_is_not_a_uid_prefix_match(self):
        self.rows.append(process(90, 10_334, 9998))
        self.fds.append((9998, "/data/media/90/Android/media/com.example.test/file"))
        result, calls = self.run_script("pre-backup", 900)
        self.assertEqual(result.stdout.split(), ["901", "902", "903", "904"])
        self.assertNotIn(["kill", "-STOP", "9998"], calls)

    def test_ce_and_de_fd_holders_in_a_clone_are_discovered(self):
        self.fds = [
            (903, "/data/user/900/com.example.test/files/open"),
            (904, "/data/user_de/900/com.example.test/files/open"),
            (1003, "/data/user/901/com.example.test/files/open"),
        ]
        result, calls = self.run_script("pre-backup", 900)
        self.assertEqual(result.stdout.split(), ["901", "902", "903", "904"])
        self.assertEqual(len(calls), 4)

    def test_no_candidates_means_no_signals(self):
        self.rows = []
        self.fds = []
        result, calls = self.run_script("pre-backup", 900)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout, "")
        self.assertEqual(calls, [])

    def test_only_foreign_candidates_means_no_signals(self):
        result, calls = self.run_script("pre-backup", 10)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout, "")
        self.assertEqual(calls, [])

    def test_failed_stop_is_not_reported_as_stopped(self):
        result, calls = self.run_script("pre-backup", 900, fail_pid="902")
        self.assertEqual(result.stdout.split(), ["901", "903", "904"])
        self.assertIn(["kill", "-STOP", "902"], calls)

    def test_resume_keeps_multiple_pids_separate(self):
        result, calls = self.run_script("post-backup", 900, pids=(901, 902))
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(calls, [["kill", "-CONT", "901"], ["kill", "-CONT", "902"]])

    def test_resume_rechecks_profile_and_system_uid(self):
        # Includes a foreign-profile PID, a system UID, and a vanished PID.
        result, calls = self.run_script("post-backup", 900, pids=(101, 901, 905, 1001, 9998))
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(calls, [["kill", "-CONT", "901"]])

    def test_resume_rejects_group_ids_and_malformed_arguments(self):
        result, calls = self.run_script("post-backup", 900, pids=("-1", "0", "00", "0901", "901 902", "901;id"))
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(calls, [])

    def test_invalid_profile_has_no_side_effects(self):
        for user in ("", "-1", "all", "900;id"):
            with self.subTest(user=user):
                result, calls = self.run_script("pre-backup", user, flags=("--suspend",))
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(calls, [])

    def test_suspend_unsuspend_and_restore_use_the_selected_profile(self):
        for action, flag, expected in (
            ("pre-backup", "--suspend", ["pm", "suspend", "--user", "901", "com.example.test"]),
            ("post-backup", "--suspend", ["pm", "unsuspend", "--user", "901", "com.example.test"]),
            ("pre-restore", "--kill", ["am", "stop-app", "--user", "901", "com.example.test"]),
        ):
            with self.subTest(action=action):
                result, calls = self.run_script(action, 901, flags=(flag,))
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertIn(expected, calls)


if __name__ == "__main__":
    unittest.main()
