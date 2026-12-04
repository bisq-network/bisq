"""Offline regression test for the workflow policy. Run after populating the Gradle cache."""

import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[2]


class WorkflowPolicyTest(unittest.TestCase):
    def test_current_workflows_and_policy_violations(self):
        with tempfile.TemporaryDirectory() as directory:
            project = Path(directory)
            gradle = project / "gradle"
            gradle.mkdir()
            for name in ("github-workflow-policy.gradle", "verification-metadata.xml", "verification-keyring.keys"):
                shutil.copy(ROOT / "gradle" / name, gradle)
            workflows = project / ".github/workflows"
            shutil.copytree(ROOT / ".github/workflows", workflows)
            (project / "settings.gradle").touch()
            (project / "build.gradle").write_text(
                "tasks.register('verifyGithubActionsSecurity')\n"
                "apply from: 'gradle/github-workflow-policy.gradle'\n"
            )
            notice = workflows / "contribution-notice.yml"
            notice.write_bytes(notice.read_text(encoding="utf-8").replace("\n", "\r\n").encode())
            # GitHub reads ON and YES as distinct strings, TRUE as true and input names regardless of case.
            (workflows / "fixture-valid.yml").write_text(
                "on: push\n"
                "permissions: {}\n"
                "env:\n"
                "  ON: one\n"
                "  YES: two\n"
                "jobs:\n"
                "  build:\n"
                "    runs-on: ubuntu-24.04\n"
                "    steps:\n"
                "      - uses: gradle/actions/setup-gradle@" + "0" * 40 + "\n"
                "        with:\n"
                "          Validate-Wrappers: TRUE\n"
            )
            wrapper = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
            command = [str(wrapper), "--offline", "-p", directory, "verifyGithubActionsSecurity"]
            subprocess.run(command, check=True)

            with notice.open("a", encoding="utf-8") as stream:
                stream.write("\n# Changed privileged workflow\n")
            (workflows / "fixture.yml").write_text(
                "on: [workflow_run]\n"
                "jobs:\n"
                "  example:\n"
                "    runs-on: ubuntu-24.04\n"
                "    steps:\n"
                "      - uses: Gradle/Actions/setup-gradle@" + "0" * 40 + "\n"
                "      - run: echo \"${{ github.head_ref }}\"\n"
            )
            (workflows / "fixture-comment.yml").write_text(
                "on: issue_comment\n"
                "permissions: {}\n"
                "jobs:\n"
                "  comment:\n"
                "    runs-on: ubuntu-24.04\n"
                "    steps:\n"
                "      - uses: Actions/GitHub-Script@" + "0" * 40 + "\n"
                "        with:\n"
                "          script: console.log('${{ github.head_ref }}')\n"
            )
            (workflows / "fixture-inputs.yml").write_text(
                "on: push\n"
                "permissions: {}\n"
                "jobs:\n"
                "  script-case:\n"
                "    runs-on: ubuntu-24.04\n"
                "    steps:\n"
                "      - uses: actions/github-script@" + "0" * 40 + "\n"
                "        with:\n"
                "          Script: console.log('${{ github.head_ref }}')\n"
                "  script-expression-key:\n"
                "    runs-on: ubuntu-24.04\n"
                "    steps:\n"
                "      - uses: actions/github-script@" + "0" * 40 + "\n"
                "        with:\n"
                "          ${{ 'script' }}: console.log(process.env.HEAD_REF)\n"
                "  wrapper-yes:\n"
                "    runs-on: ubuntu-24.04\n"
                "    steps:\n"
                "      - uses: gradle/actions/setup-gradle@" + "0" * 40 + "\n"
                "        with:\n"
                "          validate-wrappers: yes\n"
                "  wrapper-expression-inputs:\n"
                "    runs-on: ubuntu-24.04\n"
                "    steps:\n"
                "      - uses: gradle/actions/setup-gradle@" + "0" * 40 + "\n"
                "        with: ${{ fromJSON('{\"validate-wrappers\":\"true\"}') }}\n"
            )
            (workflows / "fixture-locale.yml").write_text(
                "on: push\n"
                "permissions: {}\n"
                "jobs:\n"
                "  script-upper-case:\n"
                "    runs-on: ubuntu-24.04\n"
                "    steps:\n"
                "      - uses: ACTIONS/GITHUB-SCRIPT@" + "0" * 40 + "\n"
                "        with:\n"
                "          script: console.log('${{ github.head_ref }}')\n"
                "  wrapper-upper-case:\n"
                "    runs-on: ubuntu-24.04\n"
                "    steps:\n"
                "      - uses: GRADLE/ACTIONS/SETUP-GRADLE@" + "0" * 40 + "\n"
            )
            (workflows / "fixture-duplicate.yml").write_text(
                "on: push\n"
                "permissions: {}\n"
                "permissions: {}\n"
                "jobs: {}\n"
            )
            (workflows / "fixture-empty.yml").write_text("# No workflow\n")
            # A Turkish locale lowers I to a dotless i. The policy must still match the upper case action names.
            turkish = dict(os.environ)
            turkish["GRADLE_OPTS"] = (turkish.get("GRADLE_OPTS", "") + " -Duser.language=tr -Duser.country=TR").strip()
            result = subprocess.run(command + ["--no-daemon"], env=turkish, stdout=subprocess.PIPE,
                                    stderr=subprocess.STDOUT, text=True)
            self.assertNotEqual(result.returncode, 0)
            for expected in (
                "contribution-notice.yml: privileged trigger",
                "fixture.yml: privileged trigger",
                "fixture.yml: declare top-level permissions",
                "fixture.yml: example: enable validate-wrappers",
                "fixture.yml: example: pass expressions through env",
                "fixture-comment.yml: privileged trigger",
                "fixture-comment.yml: comment: pass expressions through env",
                "fixture-inputs.yml: script-case: pass expressions through env",
                "fixture-inputs.yml: script-expression-key: use literal action input names",
                "fixture-inputs.yml: wrapper-yes: enable validate-wrappers",
                "fixture-inputs.yml: wrapper-expression-inputs: use literal action input names",
                "fixture-locale.yml: script-upper-case: pass expressions through env",
                "fixture-locale.yml: wrapper-upper-case: enable validate-wrappers",
                "fixture-duplicate.yml: fix the YAML syntax",
                "fixture-empty.yml: define the workflow as a mapping",
            ):
                self.assertIn(expected, result.stdout)


if __name__ == "__main__":
    unittest.main()
