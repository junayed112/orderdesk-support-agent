// PreToolUse guard for Bash and PowerShell. The deny rules in settings.json
// match commands by prefix; this also catches the same commands inside
// compound lines and PowerShell forms, and writes into data/ from the shell.
// Exit code 2 blocks the call and shows stderr to Claude.
import { readFileSync } from "node:fs";

const DATA = "data/ is the client's data pack and is read-only (mock_payments.py must stay unchanged)";

const BLOCKED = [
  [/\bgit\s+push\b/i, "git push is done by the user"],
  [/\bgit\s+reset\s+--hard\b/i, "git reset --hard discards work"],
  [/\brm\s+-[a-z]*r[a-z]*f|\brm\s+-[a-z]*f[a-z]*r/i, "rm -rf is not allowed"],
  [/\bRemove-Item\b[^|;]*-Recurse/i, "recursive delete is not allowed"],
  [/\bterraform\s+destroy\b/i, "terraform destroy is done by the user"],
  [/\bdocker\s+compose\s+down\b[^|;]*\s-v\b/i, "docker compose down -v deletes the database volume"],
  [/\bdocker\s+(system|volume)\s+(prune|rm)\b/i, "docker prune/volume rm is not allowed"],
  [/(^|[\s"'\/\\])\.env(?!\.example)\b/i, ".env holds secrets; use .env.example (the user creates .env)"],
  // Writing into data/: redirection or PowerShell write cmdlets targeting data/...
  [/(>>?|\bSet-Content\b|\bAdd-Content\b|\bOut-File\b|\btee\b)\s*(-\w+\s+)*["']?(\.\/)?data[\/\\]/i, DATA],
  // ...or in-place edit, delete, move or rename of anything under data/. Reading and copying FROM data/ is fine.
  [/\b(sed\s+-i|rm|mv|Remove-Item|Move-Item|Rename-Item)\b[^|;&]*\s["']?(\.\/)?data([\/\\]|\s|$)/i, DATA],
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
    process.stderr.write(`Blocked by .claude/hooks/guard-commands.mjs: ${reason}.\n`);
    process.exit(2);
  }
}
process.exit(0);
