/*
 * The browser part of the WebConsole terminal. No framework and no build step.
 *
 * Contract (TerminalPlugin.renderContent): the element #terminal has data-token, data-shell,
 * data-prompt and data-scrollback. The toolbar has #terminal-search, #terminal-prev,
 * #terminal-next, #terminal-clear, #terminal-follow, #terminal-export,
 * #terminal-theme, #terminal-font, #terminal-font-smaller, #terminal-font-size and
 * #terminal-font-larger. The two selects and the font size are empty: this file fills them from
 * the lists of terminal-logic.js. Theme and font stay in localStorage. xterm.js, addon-search.js,
 * addon-fit.js and terminal-logic.js load before this file and give the globals Terminal,
 * SearchAddon, FitAddon and TerminalLogic.
 *
 * The server cleans each output line (only color sequences stay), so this file writes the
 * event data as it is. The line editor of terminal-logic.js edits the input line. This file
 * connects it to xterm.js and sends each command to "terminal/exec".
 */
(function () {
    'use strict';

    var HISTORY_KEY = 'terminal.history';
    var SETTINGS_KEY = 'terminal.settings';

    var el = document.getElementById('terminal');
    if (!el || typeof Terminal !== 'function') {
        return;
    }

    var token = el.getAttribute('data-token') || '';
    var prompt = el.getAttribute('data-prompt') || '';
    var scrollback = parseInt(el.getAttribute('data-scrollback'), 10);
    if (!(scrollback > 0)) {
        scrollback = 50000;
    }

    var term = new Terminal({ scrollback: scrollback, convertEol: true, cursorBlink: true });
    var fitAddon = new FitAddon.FitAddon();
    var searchAddon = new SearchAddon.SearchAddon();
    term.loadAddon(fitAddon);
    term.loadAddon(searchAddon);
    term.open(el);
    var defaultFontFamily = term.options.fontFamily;

    // ---- Layout ----------------------------------------------------------------------------

    // Changes the height only when it differs, so the body observer below does not loop.
    function fit() {
        var top = el.getBoundingClientRect().top;
        var height = Math.max(200, window.innerHeight - top - 16) + 'px';
        if (el.style.height === height) {
            return;
        }
        el.style.height = height;
        try {
            fitAddon.fit();
        } catch (e) {
            // The element is not visible yet. The next resize fits again.
        }
    }
    window.addEventListener('resize', fit); // a viewport change does not always resize the body
    fit();
    // The layout is not final at the first call. The WebConsole can move the terminal up after
    // the load, without a resize event. Content above it that changes also changes the body size.
    try {
        if (typeof ResizeObserver === 'function') {
            new ResizeObserver(function () { fit(); }).observe(document.body);
        } else {
            window.requestAnimationFrame(fit);
        }
    } catch (e) {
        // No observer and no animation frame: the resize handler still fits.
    }

    // ---- Settings: theme and font ----------------------------------------------------------

    var settings = TerminalLogic.createSettings({
        load: function () { return window.localStorage.getItem(SETTINGS_KEY); },
        save: function (text) { window.localStorage.setItem(SETTINGS_KEY, text); }
    });

    function applyTheme() {
        var colors = settings.theme().colors;
        term.options.theme = colors;
        el.style.background = colors.background; // the padding around the terminal
    }

    // A font change keeps the height of #terminal, so fit() would return early: call the addon.
    // The column count changes, so the input line is drawn again.
    function applyFont() {
        term.options.fontSize = settings.fontSize();
        term.options.fontFamily = settings.font().family || defaultFontFamily;
        try {
            fitAddon.fit();
        } catch (e) {
            // The element is not visible yet. The next resize fits again.
        }
        var label = document.getElementById('terminal-font-size');
        if (label) {
            label.textContent = String(settings.fontSize());
        }
        editor.redraw();
    }

    // ---- Input line ------------------------------------------------------------------------

    var editor = TerminalLogic.createLineEditor({
        prompt: prompt,
        readOnly: el.getAttribute('data-shell') === 'false',
        columns: function () { return term.cols; },
        write: function (text) { term.write(text); },
        print: show,
        notice: dim,
        clear: function () { term.clear(); },
        send: exec,
        loadHistory: function () { return window.sessionStorage.getItem(HISTORY_KEY); },
        saveHistory: function (text) { window.sessionStorage.setItem(HISTORY_KEY, text); }
    });

    // ---- Output ----------------------------------------------------------------------------

    var follow = true;
    var queue = [];
    var flushTimer = null;
    var writes = 0;
    var holdY = null;

    // Lines go out in one write for each 16 ms. Thus the initial buffer draws the prompt once.
    function show(text) {
        queue.push(text);
        if (flushTimer === null) {
            flushTimer = window.setTimeout(flush, 16);
        }
    }

    function dim(text) {
        show('\x1b[2m' + text + '\x1b[22m');
    }

    // Follow is on, and the user does not look at a search match or a selection.
    function following() {
        return follow && !term.hasSelection() && !(search && document.activeElement === search);
    }

    function flush() {
        flushTimer = null;
        if (queue.length === 0) {
            return;
        }
        var lines = queue.join('\r\n') + '\r\n';
        queue = [];
        var toBottom = following();
        if (!toBottom && holdY === null) {
            holdY = term.buffer.active.viewportY;
        }
        writes++;
        term.write(editor.above(lines), function () {
            writes--;
            if (toBottom) {
                term.scrollToBottom();
            } else if (holdY !== null) {
                term.scrollToLine(holdY);
            }
            if (writes === 0) {
                holdY = null;
            }
        });
    }

    var lostShown = false;
    var source = new EventSource('terminal/stream');

    function onLine(e) {
        lostShown = false;
        show(e.data);
    }
    source.addEventListener('out', onLine);
    source.addEventListener('err', onLine);
    source.addEventListener('cmd', onLine);
    source.addEventListener('gone', function (e) {
        dim('[' + e.data + ' earlier lines are gone]');
    });
    source.addEventListener('done', function () {
        // Nothing more: the prompt is always on the screen.
    });
    source.addEventListener('open', function () {
        lostShown = false;
    });
    var closedShown = false;
    source.addEventListener('error', function () {
        if (source.readyState === EventSource.CLOSED) {
            // The browser does not try again (for example after a non-200 answer during a
            // restart). The token is then old too, so the page becomes read-only.
            if (!closedShown) {
                closedShown = true;
                editor.close();
                dim('[the connection is closed, load the page again]');
            }
        } else if (!lostShown) {
            lostShown = true;
            dim('[connection lost, connecting again]');
        }
    });

    // ---- Commands --------------------------------------------------------------------------

    // Sends one line. The promise gives true when the next line can go.
    function exec(line) {
        return window.fetch('terminal/exec', {
            method: 'POST',
            headers: { 'X-Terminal-Token': token },
            body: line
        }).then(function (res) {
            if (res.status === 202 || res.status === 204) {
                return true;
            }
            if (res.status === 403) {
                dim('[the page is old, load it again]');
            } else if (res.status === 503) {
                editor.close();
                dim('[shell not available]');
            } else if (res.status === 413) {
                dim('[the line is too long]');
            } else {
                dim('[the command failed: HTTP ' + res.status + ']');
            }
            return false;
        }, function () {
            dim('[the command was not sent: no connection]');
            return false;
        });
    }

    // ---- Keys ------------------------------------------------------------------------------

    term.onData(function (data) { editor.input(data); });

    term.attachCustomKeyEventHandler(function (e) {
        if (e.type !== 'keydown') {
            return true;
        }
        var key = (e.key || '').toLowerCase();
        var mod = e.ctrlKey || e.metaKey;
        if (mod && !e.altKey && key === 'c') {
            if (term.hasSelection()) {
                if (navigator.clipboard && navigator.clipboard.writeText) {
                    navigator.clipboard.writeText(term.getSelection()).catch(function () {
                        dim('[copy failed]');
                    });
                }
                return false; // xterm does not handle the key; the browser copy event also runs
            }
            if (e.ctrlKey && !e.metaKey) {
                editor.input('\x03');
            }
            return false;
        }
        if (mod && !e.altKey && key === 'v') {
            return false; // the browser paste event gives the text to onData
        }
        if (e.ctrlKey && !e.metaKey && !e.altKey && key === 'l') {
            e.preventDefault(); // xterm does not, so the browser would focus the address bar
            editor.clearScreen();
            return false;
        }
        return true;
    });

    // ---- Toolbar ---------------------------------------------------------------------------

    var search = document.getElementById('terminal-search');
    var prev = document.getElementById('terminal-prev');
    var next = document.getElementById('terminal-next');
    var clear = document.getElementById('terminal-clear');
    var followBox = document.getElementById('terminal-follow');

    function find(back) {
        var value = search ? search.value : '';
        if (value.length === 0) {
            return;
        }
        if (back) {
            searchAddon.findPrevious(value);
        } else {
            searchAddon.findNext(value);
        }
    }

    if (search) {
        search.addEventListener('keydown', function (e) {
            if (e.key === 'Enter') {
                e.preventDefault();
                find(e.shiftKey);
            }
        });
    }
    if (prev) {
        prev.addEventListener('click', function () { find(true); });
    }
    if (next) {
        next.addEventListener('click', function () { find(false); });
    }
    if (clear) {
        clear.addEventListener('click', function () {
            editor.clearScreen();
            term.focus();
        });
    }
    // The server answers with Content-Disposition: attachment, so the page stays open.
    var exportButton = document.getElementById('terminal-export');
    if (exportButton) {
        exportButton.addEventListener('click', function () {
            window.location.href = 'terminal/export';
            term.focus();
        });
    }

    var themeSelect = document.getElementById('terminal-theme');
    var fontSelect = document.getElementById('terminal-font');
    var smaller = document.getElementById('terminal-font-smaller');
    var larger = document.getElementById('terminal-font-larger');

    function fill(select, list, selected) {
        list.forEach(function (entry) {
            select.add(new Option(entry.label, entry.name));
        });
        select.value = selected.name;
    }

    function resize(step) {
        if (settings.resize(step)) {
            applyFont();
            term.focus();
        }
    }

    if (themeSelect) {
        fill(themeSelect, settings.themes, settings.theme());
        themeSelect.addEventListener('change', function () {
            if (settings.setTheme(themeSelect.value)) {
                applyTheme();
                term.focus();
            }
        });
    }
    if (fontSelect) {
        fill(fontSelect, settings.fonts, settings.font());
        fontSelect.addEventListener('change', function () {
            if (settings.setFont(fontSelect.value)) {
                applyFont();
                term.focus();
            }
        });
    }
    if (smaller) {
        smaller.addEventListener('click', function () { resize(-1); });
    }
    if (larger) {
        larger.addEventListener('click', function () { resize(1); });
    }
    if (followBox) {
        follow = followBox.checked;
        followBox.addEventListener('change', function () {
            follow = followBox.checked;
            if (follow) {
                term.scrollToBottom();
            }
        });
    }

    applyTheme();
    applyFont(); // also draws the input line
    term.focus();
})();
