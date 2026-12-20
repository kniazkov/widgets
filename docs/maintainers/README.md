# Maintaining Widgets

[Contributor workflow](../../CONTRIBUTING.md) · [Application upgrade guide](../en/operations.md) · [Обновление приложения](../ru/operations.md)

| Task / Задача | Reference / Документ |
| --- | --- |
| Build, verify and tag a release / Подготовить выпуск | [Release procedure](RELEASING.ru.md) |
| Change module boundaries / Изменить состав модулей | [Maven modules](MODULES_DESIGN.ru.md) |
| Change browser resources / Изменить браузерный код | [JavaScript source map](JAVASCRIPT.md) |
| Review transport architecture / Разобраться в архитектуре транспорта | [Transport decision](adr/0034-transport.ru.md) |
| Exercise the gallery in a browser / Проверить галерею в браузере | [Browser verification](CLOUD_VERIFICATION.ru.md) |
| Measure load / Измерить нагрузку | [Load testing](LOAD_TESTING.ru.md) |

## Release from IntelliJ IDEA

Run the shared **Release Widgets** configuration on Linux or
**Release Widgets (Windows)** on Windows from a clean checkout of
`origin/master`. It reads the root POM version, creates and pushes an annotated
release tag without force, waits for that exact tag's green **Release candidate**
workflow, and signs and uploads using the maintainer's local Maven and GPG credentials.
Finish the validated deployment with **Publish** in Central Portal.

Requirements: Git, authenticated GitHub CLI, Python 3.9+, JDK 21, Maven 3.9+,
and GnuPG. The Windows configuration uses Windows Command Prompt, not Git Bash.
If Windows is installed elsewhere, set the interpreter to your `%ComSpec%` path.
A non-mutating preflight is `scripts\release-local.cmd --check` in Command Prompt
or `bash scripts/release-local.sh --check` on Linux. In IDEA, add `--check` to
**Script options** to run only preflight. If a previous upload may have reached Central, inspect Central Portal
before attempting another upload. See [release and recovery steps](RELEASING.ru.md).
