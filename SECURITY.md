# Security policy

## Reporting a vulnerability

Please report security problems **privately**, not in a public issue:

1. Open the repository's **Security** tab on GitHub.
2. Choose **Report a vulnerability** (GitHub private vulnerability reporting).
3. Describe the problem, the affected version or commit, and how to reproduce it.

You should get a first answer within a week. Once a fix is available, the advisory is published with credit
to you, unless you prefer otherwise.

## Scope

DotLens is early, unreleased software (debug builds only). Reports are welcome about, for example:

- traffic reaching Even Realities' servers while the Even cloud switch is off;
- secrets (API keys, passwords, private calendar or feed links) leaking into logs, exports, debug bundles or
  the config file;
- the app accepting connections, commands or data it should refuse (Bluetooth, local servers, imported
  configuration files);
- anything that could make the glasses, the ring or their firmware unusable.

Bugs in the Even Realities firmware or the official app are out of scope; please report those to Even
Realities.

## Please do not

- attach real debug bundles, captures or hardware reports to a public issue without reading them first: they can
  hold device addresses, names or server URLs;
- test against servers or devices you do not own.
