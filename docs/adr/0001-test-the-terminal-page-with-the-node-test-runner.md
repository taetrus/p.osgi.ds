---
status: accepted
---

# Test the terminal page with the test runner of Node

The [design of the WebConsole terminal](../superpowers/specs/2026-11-25-webconsole-terminal-design.md) added no JavaScript
test tooling. The page script then had 470 lines, and a manual browser procedure was the only test. On 2026-12-29 the script
had 663 lines, and the procedure had 24 rows. Thus we test the logic that does not need a browser with the test runner that
is part of Node.

## Considered options

- **Only the manual procedure.** It needs no tool, but a person must do it after each change.
- **A JavaScript test library.** It adds packages. This repository keeps its dependencies to a minimum.
- **The test runner of Node.** It needs no packages. We selected this option.

## Consequences

- CI needs Node for one step. A contributor needs Node only to change the terminal page.
- The Maven build does not run these tests.
- The layout and the xterm.js behavior still need the manual procedure.
