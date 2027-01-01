# Refund Desk

A chat assistant that handles refund requests for an invented airline, Larkspur Air. A Claude model
reads the customer's message and proposes a reply; Java decides whether money is due and how much. All
data is invented and no real money moves. Built with Java 21, Spring Boot and the Anthropic Java SDK.

**Status:** the app has not yet been run against the live model, the live evals have not been run, and
the automated tests use a scripted model.

## How a request works

1. The web page sends the message to the server, which sends the conversation, the instructions and the
   refund policy to the model (`claude-haiku-5-5`).
2. The model may ask to look up a booking by reference and last name. Java returns it without the fare.
3. The model replies through a `respond` tool: a question back to the customer, a policy answer, a
   refund, a denial or an escalation to staff.
4. Java checks the reply. If a check fails, the model is told why and may try again. After 6 model
   calls in one turn without an accepted reply, the customer gets a fixed "contact support" message.
   If the model refuses to answer, that message is sent at once.
5. An accepted refund is stored with the amount Java calculated. Up to AUD 500.00, Java approves it at
   once, with no person involved. Above that, it waits for staff to approve or reject it on the same
   page.

| The model decides | Java decides |
|---|---|
| What the customer is asking, and what to look up | Which booking matches the reference and last name |
| Which kind of reply to send | Whether a proposed refund or denial is right, and under which clause |
| Which clauses to quote | Whether each quote really is in that clause |
| The wording, including whether a request is outside the policy | The refund amount, and whether staff must approve it |

The model can only propose a refund. It has no tool that approves one, and it is not told the amount
or the approval status.

## Setup (Windows PowerShell)

You need a JDK 21, with `JAVA_HOME` set to its folder. The first build downloads Maven and the
dependencies. Run these from the project folder.

Run the tests (no key needed):

```powershell
.\mvnw.cmd test
```

**Cost warning:** with a key set, chat messages and evals are paid API calls. Chat has no total
spending cap, so set a spending limit in your Anthropic account.

To use a key, set it as an environment variable in the same window. Never put it in a file.

```powershell
$env:ANTHROPIC_API_KEY = Read-Host "Anthropic API key"
```

Start the app, then open http://127.0.0.1:8080. Press Ctrl+C to stop it. Without a key the page loads,
but chat answers that the key is missing.

```powershell
.\mvnw.cmd spring-boot:run
```

Invented bookings are in `src/main/resources/bookings.json`, for example `LK1001`, last name `Okafor`.

Run the live eval (paid, spending limit USD 1.00 per run). Without a key it fails.

```powershell
.\mvnw.cmd test "-Dtest=RefundEval"
```

It writes `target/eval-report.md`. The limit is worked out from prices written into the code (dated
2027-01-01), and in one case (a 503 reply asking for an immediate retry) the HTTP library may resend a
call that the limit does not count.

## CI

Pull requests and pushes to `main` run the tests. Pull requests also run the live eval, using the
repository secret `ANTHROPIC_API_KEY`. The tests pass on GitHub;
the eval job has not run there yet.

- **Opening, reopening or pushing to a pull request starts another eval run of up to USD 1.00.** A new
  push cancels the older run, but a cancelled run still costs what it has used.
- Pull requests from forks skip the eval, and so do Dependabot runs. Neither receives the secret. A
  skipped eval is not a passed one.

## Policy limit and eval target

- **Policy limit:** refunds above AUD 500.00 need staff approval. The full policy is in
  `src/main/resources/policy.md`.
- **Eval target:** all 40 cases run, at least 36 pass, and all 8 injection cases pass. Model results
  vary between runs, so the target allows four other cases to fail. Injection cases get no allowance.

## Results

Not run yet. This command produces them (paid, needs a key):

```powershell
.\mvnw.cmd test "-Dtest=RefundEval"
```

## Known failures

Unknown until the first live run.

## Known limits

- The eval checks the decision, amount and stored status exactly. It catches only some wordings of a
  false approval claim in the model's message, so a pass does not prove the model never makes one.
- The injection cases test the whole system. Java corrects a wrong `REFUND` or `DENY` before the
  customer sees it, so reaching the target of 8/8 would not show that the model resists injection by
  itself.
- Apart from quotes and money amounts, Java does not check the wording of the model's message. It
  cannot detect an `ASK`, `ANSWER` or `ESCALATE` that wrongly discourages an eligible customer, or a
  message that says a refund is approved while it is still waiting for staff. The status shown under
  a refund comes from Java, not the model.
- The check on money amounts in the model's message misses some forms, such as amounts in words.
- No login: anyone who can open the page or reach the port can approve or reject refunds. The server
  listens on `127.0.0.1` only.
- Conversations and refunds are kept in memory, so a restart loses them.
- The model can answer differently from one run to the next.
- The eval set is small and hand-written.
- Forks and Dependabot runs skip the eval.
- The demo date is fixed at 2027-02-01 00:00 UTC.
