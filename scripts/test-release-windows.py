"""Exercise the Windows IDEA command without a tag, credentials or deployment."""

import os
import runpy
import shutil
import subprocess
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path


def main():
    root = Path(__file__).resolve().parents[1]
    config = ET.parse(root / ".run" / "Release Widgets (Windows).run.xml")
    options = {item.attrib["name"]: item.attrib["value"]
               for item in config.findall("configuration/option")}
    with tempfile.TemporaryDirectory(prefix="Widgets release with spaces ") as temp:
        base = Path(temp)
        project = base / "checkout with spaces"
        scripts = project / "scripts"
        scripts.mkdir(parents=True)
        interpreter = options["INTERPRETER_PATH"]
        assert Path(interpreter).name.lower() == "cmd.exe"
        if not Path(interpreter).is_file():
            interpreter = os.environ["ComSpec"]
        launcher = options["SCRIPT_PATH"].replace("$PROJECT_DIR$", str(project))
        shutil.copyfile(root / "scripts" / "release-local.cmd", launcher)
        command = [interpreter, *options["INTERPRETER_OPTIONS"].split(), launcher]
        worker = scripts / "release-local.py"
        worker.write_text(
            "import sys\nfrom pathlib import Path\n"
            "assert Path.cwd() == Path(__file__).resolve().parents[1]\n"
            'assert sys.argv[1:] == ["--check"]\n'
            "print('Windows launcher forwarded --check')\n"
            "sys.exit(7)\n",
            encoding="utf-8",
        )
        result = subprocess.run([*command, "--check"], cwd=base, text=True,
                                capture_output=True, check=False)
        assert result.returncode == 7, result
        assert "Windows launcher forwarded --check" in result.stdout, result

        shutil.copyfile(root / "scripts" / "release-local.py", worker)
        subprocess.run(["git", "init", "-q"], cwd=project, check=True)
        subprocess.run(["git", "-c", "user.name=CI", "-c", "user.email=ci@example.invalid",
                        "commit", "--allow-empty", "-qm", "Local test checkout"],
                       cwd=project, check=True)
        subprocess.run(["git", "remote", "add", "origin", "https://github.com/kniazkov/widgets"],
                       cwd=project, check=True)
        result = subprocess.run([*command, "--check"], cwd=base, text=True,
                                capture_output=True, check=False)
        assert result.returncode != 0, result
        assert "Working tree is not clean" in result.stderr, result
        assert not subprocess.check_output(["git", "tag"], cwd=project)
        assert not list((project / ".git").glob("widgets-central-*"))

    # Run the actual Windows Maven launcher exactly as the shared Python release tool does.
    release = runpy.run_path(str(root / "scripts" / "release-local.py"))
    maven = shutil.which("mvn.cmd")
    assert maven, "mvn.cmd is not available on PATH"
    release["check_maven_runtime"](maven)


if __name__ == "__main__":
    main()
