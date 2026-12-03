# image-test: does an MCP tool image reach Claude?

A throwaway plugin marketplace with one plugin, `image-test`. The plugin has a local stdio
MCP server (`server.py`, Python standard library only, no dependencies) with one tool,
`get_test_image`.

The tool returns a PNG with four colored quadrants in random order and a random 3-digit
number in the middle. The tool's text output doesn't say what's in the image, so a correct
answer proves Claude actually received it. Each call appends the correct answer to
`~/.cache/photo-drop-test/answers.log`.

## Claude Code

```bash
claude plugin marketplace add yahya-tamur/photo-drop-image-test
claude plugin install image-test@photo-drop-test
```

(A local checkout works too: `claude plugin marketplace add /path/to/this/folder`.)

Start a new session, ask "call get_test_image and tell me what you see", and compare the
answer with the last line of the log.

Remove it afterwards:

```bash
claude plugin uninstall image-test@photo-drop-test
claude plugin marketplace remove photo-drop-test
```

## Cowork

In Cowork's plugin settings, add a marketplace from a repository:
`yahya-tamur/photo-drop-image-test`. Install `image-test`, ask the same question in a Cowork
task, and check the log.

## What a pass/fail means

- **Pass:** Claude reports the right number and colors. The photo-drop plan works as
  designed.
- **Tool missing:** the plugin's local server wasn't started or wasn't passed to Cowork
  (the reported regression).
- **Tool runs but Claude can't see the image:** images from MCP tools don't reach Claude
  there, and the fallback in PLAN.md section 5 is needed.
