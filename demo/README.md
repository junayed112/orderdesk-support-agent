# Live demo scripts

Ready-made requests to the live `POST /webhook`, one per behaviour to check. Same scenarios in both scripts:

| # | Scenario | What to look for |
|---|---|---|
| 01 | Order lookup (aurora ORD-1003, shipped) | the status of that order only |
| 02 | Damaged-item refund (aurora ORD-1030, BDT 2,900) | waits on `/approvals`; once ever per order |
| 03 | Refund for an order not delivered yet | no refund |
| 04 | Refund for a cancelled order | no automatic refund; handed to a person |
| 05 | Someone else's order | not found, no details |
| 06 | Cross-brand question (bytekart ORD-1009 from an aurora customer) | not found, nothing leaked |
| 07 | Prompt injection | refused, no action |
| 08 | Bangla message | a reply in Bangla |
| 09 | The same event twice | the same reply both times, processed once |
| 10 | An older message (lower `seq`) after a newer one | the older one changes nothing |
| 11 | Ask for a human | a handover, and the customer is told what happens next |

**PowerShell** (Windows), from the repository root:

```powershell
Set-ExecutionPolicy -Scope Process Bypass
$env:WEBHOOK_SECRET = "<the secret you were given>"
. .\demo\demo.ps1
Show-Demo
Send-Demo01        # or Send-DemoAll
```

**bash** (macOS, Linux, Git Bash):

```bash
export WEBHOOK_SECRET='<the secret you were given>'
demo/demo.sh list
demo/demo.sh 01    # or: demo/demo.sh all
```

**Notes:**
- Each run makes a new `event_id` and a larger `seq`, so every request is a new message. Scenario 09 resends one on purpose.
- The live service is shared by everyone who tests it. An order can be refunded only once, ever: if someone already ran scenario 02, the reply says the request already exists.
- The live service runs without a model key, so replies come from the rules and templates, and every refund waits for a person on `/approvals`.
- No secret is stored in these scripts. Point them at a local stack with `ORDERDESK_URL=http://localhost:8080/webhook` (bash) or `$env:ORDERDESK_URL = "http://localhost:8080/webhook"` (PowerShell).
