/*
 * The rules of the WebConsole terminal page that do not use the DOM. No framework and no build
 * step. terminal.js connects them to xterm.js, the event stream and the requests.
 *
 * The browser loads this file before terminal.js and gets the global TerminalLogic. The tests in
 * res_test/ load it in Node with require().
 */
(function (root) {
    'use strict';

    var HISTORY_MAX = 200;
    var ERASE = '\r\x1b[2K\x1b[J';

    /*
     * The line editor: text, cursor, line wrap, history and paste. Keys and pasted text go in,
     * in the form that xterm.js gives them. Screen text and commands go out through "page":
     *
     *   prompt             the text before the input line
     *   readOnly           true: no input line, and the keys do nothing
     *   columns()          the width of the screen
     *   write(text)        writes text to the screen now
     *   print(line)        shows a full line above the input line
     *   notice(text)       shows a message of the page above the input line
     *   clear()            clears the screen, but not the row of the cursor
     *   send(line)         sends one command. The promise gives true when the next line can go
     *   loadHistory()      the stored history, or null. It can throw
     *   saveHistory(text)  stores the history. It can throw
     *
     * The editor writes nothing until the first redraw().
     */
    function createLineEditor(page) {
        var prompt = page.prompt;
        var open = !page.readOnly;
        var buffer = '';
        var cursor = 0;
        var drawnRow = 0; // the row of the terminal cursor inside the drawn input line
        var shown = false; // the input line is on the screen
        var pasted = null; // lines of a paste that wait for Enter or Esc
        var sending = Promise.resolve(); // the chain of commands: one at a time, in order

        var history = loadHistory();
        var historyIndex = history.length;
        var draft = '';

        // ---- History -----------------------------------------------------------------------

        function loadHistory() {
            try {
                var value = JSON.parse(page.loadHistory() || '[]');
                return Array.isArray(value) ? value.slice(-HISTORY_MAX) : [];
            } catch (e) {
                return [];
            }
        }

        function remember(line) {
            if (history.length === 0 || history[history.length - 1] !== line) {
                history.push(line);
                if (history.length > HISTORY_MAX) {
                    history.splice(0, history.length - HISTORY_MAX);
                }
                try {
                    page.saveHistory(JSON.stringify(history));
                } catch (e) {
                    // No storage: the history stays in memory for this page only.
                }
            }
            historyIndex = history.length;
            draft = '';
        }

        function historyMove(step) {
            var next = historyIndex + step;
            if (next < 0 || next > history.length) {
                return;
            }
            if (historyIndex === history.length) {
                draft = buffer;
            }
            historyIndex = next;
            buffer = next === history.length ? draft : history[next];
            cursor = buffer.length;
            redraw();
        }

        // ---- Screen text -------------------------------------------------------------------

        // Returns the text that removes the drawn input line. The cursor ends at column 0.
        function eraseText() {
            if (!shown) {
                return '';
            }
            shown = false;
            var up = drawnRow > 0 ? '\x1b[' + drawnRow + 'A' : '';
            drawnRow = 0;
            return up + ERASE;
        }

        // Returns the text that draws the prompt and the buffer, and puts the cursor at its index.
        // One column for each character: wide characters can move the cursor wrongly.
        function drawText() {
            if (!open) {
                return '';
            }
            var cols = Math.max(1, page.columns());
            var text = prompt + buffer;
            var out = text;
            var length = text.length;
            if (length > 0 && length % cols === 0) {
                out += ' \b'; // leaves the pending-wrap state, so the cursor is on the next row
            }
            var endRow = Math.floor(length / cols);
            var target = prompt.length + cursor;
            var row = Math.floor(target / cols);
            var col = target % cols;
            if (endRow > row) {
                out += '\x1b[' + (endRow - row) + 'A';
            }
            out += '\r';
            if (col > 0) {
                out += '\x1b[' + col + 'C';
            }
            drawnRow = row;
            shown = true;
            return out;
        }

        // Draws the input line again, for example after a change of the width.
        function redraw() {
            page.write(eraseText() + drawText());
        }

        // Returns the text that writes these lines and keeps the input line below them. Each line
        // needs a line break at its end.
        function above(lines) {
            return eraseText() + lines + drawText();
        }

        function clearScreen() {
            page.clear(); // keeps the row of the cursor, so the input line is drawn again
            redraw();
        }

        // Removes the input line. From now on, the page shows output only.
        function close() {
            open = false;
            page.write(eraseText());
        }

        // ---- Commands ----------------------------------------------------------------------

        // Sends the lines one after the other. Each request completes before the next one starts,
        // also across two calls. After a failure, the other lines of the same call do not go.
        function sendAll(lines) {
            sending = sending.then(function () {
                var chain = Promise.resolve(true);
                lines.forEach(function (line) {
                    chain = chain.then(function (ok) {
                        if (!ok) {
                            return false;
                        }
                        remember(line);
                        return page.send(line);
                    });
                });
                return chain;
            });
        }

        function enter() {
            var line = buffer;
            buffer = '';
            cursor = 0;
            if (line.trim().length === 0) {
                // A real console writes an empty prompt line. Only this page shows it.
                page.print(prompt);
                redraw();
                return;
            }
            redraw();
            sendAll([line]);
        }

        // ---- Keys and paste ----------------------------------------------------------------

        // Printable characters only. A tab becomes a space. Typed text and each pasted line use it.
        function printable(text) {
            return text.replace(/\t/g, ' ').replace(/[\x00-\x1f\x7f]/g, '');
        }

        function insert(text) {
            text = printable(text);
            if (text.length === 0) {
                return;
            }
            buffer = buffer.slice(0, cursor) + text + buffer.slice(cursor);
            cursor += text.length;
            redraw();
        }

        function clearLine() {
            buffer = '';
            cursor = 0;
            historyIndex = history.length;
            redraw();
        }

        function paste(text) {
            var lines = text.replace(/\r\n?/g, '\n').split('\n').map(printable).filter(function (l) {
                return l.trim().length > 0;
            });
            if (lines.length === 0) {
                return;
            }
            if (lines.length === 1) {
                insert(lines[0]); // one line with a line break at the end: insert it, do not run it
                return;
            }
            pasted = lines;
            page.notice('[paste: ' + lines.length + ' lines. Enter = run all, Esc = cancel]');
        }

        var KEYS = {
            '\x1b[A': function () { historyMove(-1); },
            '\x1bOA': function () { historyMove(-1); },
            '\x1b[B': function () { historyMove(1); },
            '\x1bOB': function () { historyMove(1); },
            '\x1b[C': function () { if (cursor < buffer.length) { cursor++; redraw(); } },
            '\x1bOC': function () { if (cursor < buffer.length) { cursor++; redraw(); } },
            '\x1b[D': function () { if (cursor > 0) { cursor--; redraw(); } },
            '\x1bOD': function () { if (cursor > 0) { cursor--; redraw(); } },
            '\x1b[H': function () { cursor = 0; redraw(); },
            '\x1bOH': function () { cursor = 0; redraw(); },
            '\x1b[1~': function () { cursor = 0; redraw(); },
            '\x1b[F': function () { cursor = buffer.length; redraw(); },
            '\x1bOF': function () { cursor = buffer.length; redraw(); },
            '\x1b[4~': function () { cursor = buffer.length; redraw(); },
            '\x1b[3~': function () {
                if (cursor < buffer.length) {
                    buffer = buffer.slice(0, cursor) + buffer.slice(cursor + 1);
                    redraw();
                }
            },
            '\x7f': function () {
                if (cursor > 0) {
                    buffer = buffer.slice(0, cursor - 1) + buffer.slice(cursor);
                    cursor--;
                    redraw();
                }
            },
            '\r': enter,
            '\x03': clearLine,
            '\x0c': clearScreen
        };
        KEYS['\b'] = KEYS['\x7f'];

        // Takes one piece of data from xterm.js: a key, typed text or a paste.
        function input(data) {
            if (!open) {
                return;
            }
            if (pasted !== null) {
                if (data === '\r') {
                    var lines = pasted;
                    pasted = null;
                    sendAll(lines);
                } else if (data === '\x1b') {
                    pasted = null;
                    page.notice('[paste canceled]');
                }
                return;
            }
            var key = KEYS[data];
            if (key) {
                key();
                return;
            }
            if (data.charAt(0) === '\x1b' && data.indexOf('\x1b[200~') !== 0) {
                return; // an other function key
            }
            // A paste: bracketed or not. Text with a line break is a list of commands.
            var text = data.replace(/\x1b\[20[01]~/g, '');
            if (/[\r\n]/.test(text)) {
                paste(text);
            } else {
                insert(text);
            }
        }

        return { input: input, redraw: redraw, above: above, clearScreen: clearScreen, close: close };
    }

    var api = { createLineEditor: createLineEditor };
    if (typeof module === 'object' && module.exports) {
        module.exports = api;
    } else {
        root.TerminalLogic = api;
    }
})(this);
