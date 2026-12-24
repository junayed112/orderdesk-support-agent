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

const DATA = "data/ is the client's data pack and is read-only (mock_payments.py must stay unchanged)";

// `git` followed by any global options, then the subcommand.
// Matches: git push, git -C . push, git --no-pager push, git -c a=b push, git --git-dir=x push
const GIT = String.raw`\bgit(?:\s+(?:-C|-c|--git-dir|--work-tree|--namespace|--exec-path)(?:=|\s+)\S+|\s+--?[\w-]+)*\s+`;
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
  [git(String.raw`config\b[^|;&]*\bcore\.hooksPath\b`), "changing core.hooksPath disables the git safety hooks"],
  [git(String.raw`config\b[^|;&]*\balias\.`), "git aliases can hide blocked commands"],
  [/--no-verify\b/i, "--no-verify skips the git safety hooks"],
  [/\bgh\s+(pr\s+merge|release\s+create|repo\s+(delete|edit))\b/i, "merging, releasing and repo settings are done by the user"],

  // --- deleting and destroying
  [/\brm\s+-[a-z]*r[a-z]*f|\brm\s+-[a-z]*f[a-z]*r/i, "rm -rf is not allowed"],
  [/\bRemove-Item\b[^|;]*-Recurse/i, "recursive delete is not allowed"],
  [/\bterraform\s+destroy\b/i, "terraform destroy is done by the user"],
  [/\bdocker\s+compose\s+down\b[^|;]*\s-v\b/i, "docker compose down -v deletes the database volume"],
  [/\bdocker\s+(system|volume)\s+(prune|rm)\b/i, "docker prune/volume rm is not allowed"],

  // --- secrets
  [/(^|[\s"'\/\\=])\.env(?!\.example)\b/i, ".env holds secrets; use .env.example (the user creates .env)"],
  [/(^|[\s"'\/\\=])\.e[^\s"'\/\\]*[*?\[]/i, "wildcards that can match .env are not allowed; name the file"],

  // --- hiding commands
  [/\|\s*(?:sudo\s+)?(?:ba|z|da|k)?sh\b|\|\s*(?:pwsh|powershell|iex|Invoke-Expression)\b/i, "piping text into a shell can hide blocked commands"],
  [/\b(?:iex|Invoke-Expression)\b/i, "Invoke-Expression can hide blocked commands"],
  [/\beval\s/i, "eval can hide blocked commands"],

  // --- writing into data/
  [/(>>?|\bSet-Content\b|\bAdd-Content\b|\bOut-File\b|\btee\b)\s*(-\w+\s+)*["']?(\.\/)?data[\/\\]/i, DATA],
  [/\b(sed\s+-i|rm|mv|Remove-Item|Move-Item|Rename-Item|truncate|chmod|touch)\b[^|;&]*\s["']?(\.\/)?data([\/\\]|\s|$)/i, DATA],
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
