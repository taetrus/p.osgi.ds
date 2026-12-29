/*
 * The browser part of the WebConsole terminal. No framework and no build step.
 *
 * Contract (TerminalPlugin.renderContent): the element #terminal has data-token, data-shell,
 * data-prompt and data-scrollback. The toolbar has #terminal-search, #terminal-prev,
 * #terminal-next, #terminal-clear, #terminal-follow, #terminal-export,
 * #terminal-theme, #terminal-font, #terminal-font-smaller, #terminal-font-size and
 * #terminal-font-larger. The option values of the two selects are the keys of THEMES and FONTS
 * below. Theme and font stay in localStorage. xterm.js, addon-search.js, addon-fit.js and
 * terminal-logic.js load before this file and give the globals Terminal, SearchAddon, FitAddon
 * and TerminalLogic.
 *
 * The server cleans each output line (only color sequences stay), so this file writes the
 * event data as it is. The line editor of terminal-logic.js edits the input line. This file
 * connects it to xterm.js and sends each command to "terminal/exec".
 */
(function () {
    'use strict';

    var HISTORY_KEY = 'terminal.history';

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

    var SETTINGS_KEY = 'terminal.settings';
    var FONT_MIN = 10;
    var FONT_MAX = 24;
    var FONT_DEFAULT = 15; // the xterm.js default, so the first look does not change
    var MONO = ', monospace';
    var FONTS = {
        'default': null, // the xterm.js default (defaultFontFamily)
        menlo: 'Menlo, Monaco' + MONO,
        consolas: 'Consolas, "Lucida Console"' + MONO,
        dejavu: '"DejaVu Sans Mono", "Liberation Mono"' + MONO,
        courier: '"Courier New", Courier' + MONO
    };
    // Each theme other than Dark sets all 16 ANSI colors, so the red of an error line stays
    // readable on its background. Dark is the xterm.js default: the look before themes existed.
    var THEMES = {
        dark: { background: '#000000', foreground: '#ffffff' },
        light: {
            background: '#ffffff', foreground: '#1f2328', cursor: '#1f2328', cursorAccent: '#ffffff',
            selectionBackground: '#b6d7ff',
            black: '#24292f', red: '#cf222e', green: '#116329', yellow: '#7d4e00',
            blue: '#0969da', magenta: '#8250df', cyan: '#1b7c83', white: '#6e7781',
            brightBlack: '#57606a', brightRed: '#a40e26', brightGreen: '#1a7f37', brightYellow: '#633c01',
            brightBlue: '#218bff', brightMagenta: '#a475f9', brightCyan: '#3192aa', brightWhite: '#8c959f'
        },
        contrast: {
            background: '#000000', foreground: '#ffffff', cursor: '#ffff00', cursorAccent: '#000000',
            selectionBackground: '#ffffff', selectionForeground: '#000000',
            black: '#000000', red: '#ff5555', green: '#55ff55', yellow: '#ffff55',
            blue: '#6ca8ff', magenta: '#ff77ff', cyan: '#55ffff', white: '#ffffff',
            brightBlack: '#b0b0b0', brightRed: '#ff8080', brightGreen: '#80ff80', brightYellow: '#ffff80',
            brightBlue: '#99c2ff', brightMagenta: '#ff99ff', brightCyan: '#80ffff', brightWhite: '#ffffff'
        },
        solarized: {
            background: '#002b36', foreground: '#93a1a1', cursor: '#93a1a1', cursorAccent: '#002b36',
            selectionBackground: '#274642',
            // red: brighter than the Solarized #dc322f (3.3:1), for 5.0:1 on the background
            black: '#073642', red: '#ff5f56', green: '#859900', yellow: '#b58900',
            blue: '#268bd2', magenta: '#d33682', cyan: '#2aa198', white: '#eee8d5',
            brightBlack: '#657b83', brightRed: '#cb4b16', brightGreen: '#859900', brightYellow: '#b58900',
            brightBlue: '#268bd2', brightMagenta: '#6c71c4', brightCyan: '#2aa198', brightWhite: '#fdf6e3'
        }
    };

    function own(map, key) {
        return typeof key === 'string' && Object.prototype.hasOwnProperty.call(map, key);
    }

    // Each field falls back alone, so one bad value does not reset the others.
    function loadSettings() {
        var value = {};
        try {
            value = JSON.parse(window.localStorage.getItem(SETTINGS_KEY) || '{}') || {};
        } catch (e) {
            value = {};
        }
        var size = value.fontSize;
        return {
            theme: own(THEMES, value.theme) ? value.theme : 'dark',
            fontFamily: own(FONTS, value.fontFamily) ? value.fontFamily : 'default',
            fontSize: typeof size === 'number' && size % 1 === 0 && size >= FONT_MIN && size <= FONT_MAX
                ? size : FONT_DEFAULT
        };
    }

    var settings = loadSettings();

    function saveSettings() {
        try {
            window.localStorage.setItem(SETTINGS_KEY, JSON.stringify(settings));
        } catch (e) {
            // No storage: the settings last for this page only.
        }
    }

    function applyTheme() {
        var theme = THEMES[settings.theme];
        term.options.theme = theme;
        el.style.background = theme.background; // the padding around the terminal
    }

    // A font change keeps the height of #terminal, so fit() would return early: call the addon.
    // The column count changes, so the input line is drawn again.
    function applyFont() {
        term.options.fontSize = settings.fontSize;
        term.options.fontFamily = FONTS[settings.fontFamily] || defaultFontFamily;
        try {
            fitAddon.fit();
        } catch (e) {
            // The element is not visible yet. The next resize fits again.
        }
        var label = document.getElementById('terminal-font-size');
        if (label) {
            label.textContent = String(settings.fontSize);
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

    function changed(apply) {
        apply();
        saveSettings();
        term.focus();
    }

    function resize(step) {
        var size = settings.fontSize + step;
        if (size >= FONT_MIN && size <= FONT_MAX) {
            settings.fontSize = size;
            changed(applyFont);
        }
    }

    if (themeSelect) {
        themeSelect.value = settings.theme;
        themeSelect.addEventListener('change', function () {
            if (own(THEMES, themeSelect.value)) {
                settings.theme = themeSelect.value;
                changed(applyTheme);
            }
        });
    }
    if (fontSelect) {
        fontSelect.value = settings.fontFamily;
        fontSelect.addEventListener('change', function () {
            if (own(FONTS, fontSelect.value)) {
                settings.fontFamily = fontSelect.value;
                changed(applyFont);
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
