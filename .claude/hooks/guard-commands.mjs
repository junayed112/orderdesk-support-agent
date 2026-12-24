// PreToolUse guard for Bash and PowerShell (Claude Code).
//
// The deny rules in settings.json match commands by prefix. This hook also
// catches the same commands written other ways: inside compound lines, with
// git global options (`git -C . push`), through aliases, inline interpreter
// code, wildcards, and code piped into a shell.
//
// It is a guardrail against mistakes, not a security boundary: a determined
// process can always hide a command (for example inside a script file).
// The backstops are .githooks/ (pre-push, pre-commit), the data/ checksum
// check in CI, and GitHub branch rules.
//
// Exit code 2 blocks the call and shows stderr to Claude.
import { readFileSync } from "node:fs";

// A path into data/: data/x, ./data/x, .\\data\\x, E:\\repo\\data\\x, /c/repo/data/x
const DATA_PATH = String.raw`["']?(?:[^\s"'|;&]*[\/\\])?data`;

const DATA = "data/ is the client's data pack and is read-only (mock_payments.py must stay unchanged)";

// `git` followed by any global options, then the subcommand.
// Matches: git push, git -C . push, git -C "my dir" push, git --no-pager push, git -c a=b push,
// git --git-dir=x push
const OPT_VALUE = String.raw`(?:"[^"]*"|'[^']*'|\S+)`;
const GIT = String.raw`\bgit(?:\s+(?:-C|-c|--git-dir|--work-tree|--namespace|--exec-path|--config-env)(?:=|\s+)` + OPT_VALUE + String.raw`|\s+--?[\w-]+)*\s+`;
const git = (rest, flags = "i") => new RegExp(GIT + rest, flags);

// Inline interpreter code: python -c, node -e, perl -e, ruby -e, pwsh -Command, ...
const INLINE = String.raw`\b(?:python3?|py|node|deno|bun|perl|ruby|php|pwsh|powershell)(?:\.exe)?\b[^|;&]*?\s(?:-c|-e|-p|--eval|--print|-Command|-EncodedCommand)\b`;
const WRITE_WORDS = String.raw`(?:write|append|unlink|remove|rename|truncate|rmtree|rmSync|Set-Content|Add-Content|Out-File|open\s*\([^)]*['"][wax+])`;

const BLOCKED = [
  // --- git: publishing, history, safety nets
  [git(String.raw`push\b`), "git push is done by the user"],
  [git(String.raw`reset\b[^|;&]*--hard\b`), "git reset --hard discards work"],
  [git(String.raw`rebase\b`), "git rebase rewrites history"],
  [git(String.raw`clean\b[^|;&]*\s-[a-z]*f`), "git clean -f deletes untracked files"],
  [git(String.raw`branch\b[^|;&]*\s-D\b`, ""), "git branch -D deletes a branch"],
  // core.hooksPath in any form: git config, git -c, --config-env, GIT_CONFIG_* variables (finding 1)
  [/hooksPath/i, "changing core.hooksPath disables the git safety hooks"],
  [/\bGIT_CONFIG_(?:PARAMETERS|COUNT|KEY_\d+|VALUE_\d+)\b/i, "GIT_CONFIG_* variables can change git settings for one command"],
  // aliases defined in config or for one command with -c (finding 2)
  [/\bgit\b[^|;&]*\balias\./i, "git aliases can hide blocked commands"],
  [/--no-verify\b/i, "--no-verify skips the git safety hooks"],
  // git commit -n is the short form of --no-verify, also inside a flag cluster like -anm (finding 1)
  [git(String.raw`commit\b[^|;&]*\s-(?!-)[a-zA-Z]*n[a-zA-Z]*(?=\s|$)`, ""), "git commit -n skips the git safety hooks"],
  // hiding from the pre-push agent check by removing the agent marker
  [/\bunset\s+[^|;&]*\bCLAUDE|\benv\s+[^|;&]*-u\s*CLAUDE|\bCLAUDECODE\s*=|env:CLAUDE/i, "the CLAUDE* environment variables tell the git hooks an agent is running"],
  [/\bgh\s+(pr\s+merge|release\s+create|repo\s+(delete|edit))\b/i, "merging, releasing and repo settings are done by the user"],

  // --- deleting and destroying
  [/\brm\s+-[a-z]*r[a-z]*f|\brm\s+-[a-z]*f[a-z]*r/i, "rm -rf is not allowed"],
  [/\bRemove-Item\b[^|;]*-Recurse/i, "recursive delete is not allowed"],
  [/\bterraform\s+destroy\b/i, "terraform destroy is done by the user"],
  [/\bdocker\s+compose\s+down\b[^|;]*\s-v\b/i, "docker compose down -v deletes the database volume"],
  [/\bdocker\s+(system|volume)\s+(prune|rm)\b/i, "docker prune/volume rm is not allowed"],

  // --- secrets
  [/(^|[\s"'\/\\=*?])\.env(?!\.example)\b/i, ".env holds secrets; use .env.example (the user creates .env)"],
  [/[*?]env\b(?!\.example)/i, "wildcards that can match .env are not allowed; name the file"],
  [/(^|[\s"'\/\\=])\.e[^\s"'\/\\]*[*?\[]/i, "wildcards that can match .env are not allowed; name the file"],

  // --- hiding commands
  [/\|\s*(?:sudo\s+)?(?:ba|z|da|k)?sh\b|\|\s*(?:pwsh|powershell|iex|Invoke-Expression)\b/i, "piping text into a shell can hide blocked commands"],
  [/\b(?:iex|Invoke-Expression)\b/i, "Invoke-Expression can hide blocked commands"],
  [/\beval\s/i, "eval can hide blocked commands"],

  // --- writing into data/
  [new RegExp(String.raw`(>>?|\bSet-Content\b|\bAdd-Content\b|\bOut-File\b|\bClear-Content\b|\bNew-Item\b|\btee\b)\s*(-\w+\s+)*` + DATA_PATH + String.raw`[\/\\]`, "i"), DATA],
  [new RegExp(String.raw`\b(sed\s+-i|rm|del|mv|Remove-Item|Move-Item|Rename-Item|truncate|chmod|touch|dd)\b[^|;&]*\s` + DATA_PATH + String.raw`([\/\\]|["']?\s|["']?$)`, "i"), DATA],
  // copying INTO data/: the destination is the last argument, or named with -t / -Destination
  [new RegExp(String.raw`\b(cp|Copy-Item|copy|xcopy|robocopy|install|rsync|ln)\b[^|;&]*\s` + DATA_PATH + String.raw`([\/\\][^\s|;&"']*)?["']?\s*($|[|;&])`, "i"), DATA],
  [new RegExp(String.raw`(\s-t\s+|-Destination\s+)` + DATA_PATH + String.raw`([\/\\]|["']?\s|["']?$)`, "i"), DATA],
  [new RegExp(INLINE + String.raw`(?=[\s\S]*data[\/\\])(?=[\s\S]*` + WRITE_WORDS + ")", "i"), DATA],
];

let command = "";
try {
  const input = JSON.parse(readFileSync(0, "utf8"));
  command = String(input?.tool_input?.command ?? "");
} catch {
  process.exit(0); // unreadable input: let the normal permission system decide
}

for (const [pattern, reason] of BLOCKED) {
  if (pattern.test(command)) {
    process.stderr.write(
      `Blocked by .claude/hooks/guard-commands.mjs: ${reason}.\n` +
      `Do not try another way to run it. Tell the user what you wanted to do and why.\n`
    );
    process.exit(2);
  }
}
process.exit(0);
