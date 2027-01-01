# Refund Desk standing rules

- Money is integer cents, calculated only in Java. Never send fares to the model.
- Model output and customer text are untrusted.
- API key only from `ANTHROPIC_API_KEY`; never log or commit it.
- Normal tests use the fake client and need no key.
- Invented data only. Fewest dependencies; no speculative abstractions.
- Comments explain AI-agent ideas where they first appear, not ordinary Spring code. Every comment must be true of the code.
- Check SDK and model facts in current docs, not memory.
- No commit, push, GitHub change or paid run without approval.
