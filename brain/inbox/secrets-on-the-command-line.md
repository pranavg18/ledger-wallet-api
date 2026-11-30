---
type: research
created: 2026-12-01
author: rudra-shroff06
tags: [security, secrets, cli, windows, demo]
requirements: [NFR-SEC-3, NFR-SEC-4, NFR-OBS-2, SK-5]
sources: [https://man7.org/linux/man-pages/man5/proc_pid_cmdline.5.html, https://learn.microsoft.com/en-us/windows/win32/cimwin32prov/win32-process, https://www.gnu.org/software/bash/manual/html_node/Bash-Variables.html, https://learn.microsoft.com/en-us/powershell/module/psreadline/about/about_psreadline, https://docs.usebruno.com/bru-cli/run/overview]
---

# Keeping secrets off the command line

**TL;DR:** A secret passed as a command-line argument can be seen in more places than the person
typing it expects. Other processes can read the arguments, shells keep a history of them, and a
wrapper like `npx` may print them. Pass secrets through environment variables or files instead.

## My takeaway

I found this the practical way. To test the Bruno demo requests I ran
`npx @usebruno/cli@4.4.0 run … --env-var adminToken=…`, as Bruno's docs suggest for secrets. npm
(12.0.2) printed an `npm notice run bru run …` line with the whole command, token included, into
my output log. Only a throwaway local token was exposed and the logs were deleted, but in the
Stage 4 demo that line would have been on screen and in the recording.

## Key ideas

- **Arguments are readable by other processes.** On Linux, `/proc/<pid>/cmdline` holds a running
  process's complete command line. On Windows, the `Win32_Process` class exposes each process's
  `CommandLine`. Task managers and monitoring tools show the same.
- **Shells keep history.**
  - **Bash** saves every command unless `HISTCONTROL` says otherwise. `ignorespace` skips lines
    that start with a space.
  - **PowerShell (PSReadLine)** keeps a history file per host under
    `$Env:APPDATA\Microsoft\Windows\PowerShell\PSReadLine` on Windows. It skips lines containing
    words such as `password`, `token`, `apikey` or `secret`, and since 2.2.0 it uses the parsed
    command to decide. That's a heuristic: a token in a variable with another name is still saved.
- **Wrappers may echo the command.** `npx` printed the full command before running it. The tool
  you call may be careful, but the launcher in front of it isn't necessarily.
- **Tools often suggest the risky way.** Bruno's CLI docs recommend `--env-var` for secrets,
  because secrets set in the app aren't persisted for the CLI. `--env-file` is the alternative
  they also document.

## Implications for our project

- **NFR-SEC-3:** configuration secrets come from environment variables. `ADMIN_TOKEN` and
  `LEDGER_HMAC_KEY` are read from the environment, and `simulate-transfer` reads `ADMIN_TOKEN`
  only from the environment, never from an argument, and never prints it (SK-5).
- **Bruno CLI:** keep `adminToken` in a separate environment file, for example
  `api-client/environments/demo.bru`. `.gitignore` keeps every environment file except `local.bru`
  and `local-alt-port.bru` out of Git. Then run with `--env demo`. #163 adds this advice to the
  `api-client` README.
- **Demo (NFR-SEC-4):** in the Bruno app the token stays in the environment's secret field. Set it
  before recording starts, and never type it in a terminal while the screen is shared.
- **Logs (NFR-OBS-2):** the request logging must never record the `X-Admin-Token` header or an
  argument holding a token. The same rule applies to our own evidence: before attaching a run log to
  a PR, search it for the token's value, as the T3.16 and #163 runs did.
- **If a token leaks:** rotate it. A local throwaway token only needs a new value, but a shared one
  must be changed wherever it is used.

## Related

- [[admin-endpoint-protection]]: why the admin token exists and how it's compared
- [[bruno-collections-as-demo-scripts]]: where the `--env-var` habit comes from
- [[github-actions-maven-gitleaks]]: secret scanning in CI, which only catches what reaches Git
- [[engineering-process]]
