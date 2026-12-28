# Outside check

The server can run while nobody reaches it, for example when the tunnel is closed. Then the notices still go out and the waiting period still ends, but the owner cannot open the cabinet to cancel (section 13.4 of [the notification document](../../docs/13-notification-reliability.md)). Nothing on the server can notice this, so a scheduled GitHub workflow looks from outside and writes to the operator.

| | |
|---|---|
| What is asked | `/api/v1/health`, the first step of a login (it reads the database), the cabinet `/` and the check-in page `/checkin` |
| When | Every 5 minutes, the shortest interval of GitHub |
| What counts as an outage | A page that fails 3 times with 20 seconds between the attempts |
| Who is told | The operator, by a Telegram bot: once when it starts, once when it ends. A new outage also fails the run, and GitHub sends an email about that to the author of the workflow |

## Switch on

The check is off by default. In the settings of the repository, *Secrets and variables*, *Actions*:

1. Secrets: `STAND_URL` (the public address, for example `https://name.tailnet.ts.net`), `OPERATOR_BOT_TOKEN` (your own test bot; sending does not disturb a stand that polls the same bot) and `OPERATOR_CHAT_ID` (your numeric Telegram ID; press Start in that bot first).
2. Variable: `STAND_MONITOR` = `on`.
3. *Actions*, *Outside check*, *Run workflow* for the first run.

Set `STAND_MONITOR` to `off` before you stop the stand on purpose.

By hand, with the same three values in the environment: `node scripts/monitor/check.mjs`. Tests: `node --test scripts/monitor/check.test.mjs`.

## Limits

- GitHub may start a scheduled run late or skip it under load. The waiting period lasts days, so a late alert still leaves time.
- In a public repository GitHub switches scheduled workflows off after 60 days without activity.
- The logs of a public repository are public. They name the failing page and never the address.
- It looks from GitHub's network. An address that is blocked only in one country or by one provider looks healthy from there.
