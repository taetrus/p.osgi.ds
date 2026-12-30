/*
 * Tests of res/terminal-logic.js with the test runner of Node. No packages and no browser.
 * Run from the root of the repository:
 *
 *     node --test com.kk.pde.ds.webconsole.terminal/res_test/terminal-logic.test.js
 *
 * The tests give keys and pasted text to the line editor, in the form that xterm.js gives them to
 * the page. They examine the screen and the commands. The screen is a real xterm.js without a
 * window, so the line wrap at the right edge is the wrap of the page.
 * For the settings, they give the text that the browser stored. They examine the selected theme,
 * font and size, and the text that goes back into the storage.
 * The folder res_test/ is not in build.properties, so the bundle does not contain it.
 */
'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { Terminal } = require('../res/xterm.js');
const { createLineEditor, createSettings } = require('../res/terminal-logic.js');

const ENTER = '\r';
const UP = '\x1b[A';
const DOWN = '\x1b[B';
const CTRL_C = '\x03';
const CTRL_L = '\x0c';
const LEFT = '\x1b[D';
const RIGHT = '\x1b[C';
const HOME = '\x1b[H';
const END = '\x1b[F';
const ESC = '\x1b';
const DELETE = '\x1b[3~';
const BACKSPACE = '\x7f';

// A small page: it connects the line editor to a screen, as terminal.js does.
function openPage({
    cols = 40, rows = 8, history = null, storage = true, readOnly = false, answer = () => true
} = {}) {
    const term = new Terminal({ cols, rows, convertEol: true });
    const commands = [];
    const stored = { history }; // the storage of the browser tab
    const editor = createLineEditor({
        prompt: 'osgi> ',
        readOnly,
        columns: () => term.cols,
        write: (text) => term.write(text),
        print: (line) => term.write(editor.above(line + '\r\n')),
        notice: (text) => term.write(editor.above(text + '\r\n')),
        clear: () => term.clear(),
        send: (line) => {
            commands.push(line);
            return Promise.resolve(answer(line)); // true when the next line can go
        },
        loadHistory: () => {
            assert.ok(storage, 'no access'); // a browser can refuse the storage
            return stored.history;
        },
        saveHistory: (text) => {
            assert.ok(storage, 'no access');
            stored.history = text;
        }
    });
    editor.redraw();
    return {
        stored,
        // One line of the event stream.
        output: (line) => term.write(editor.above(line + '\r\n')),
        clearScreen: () => editor.clearScreen(),
        close: () => editor.close(),
        // The clipboard text as xterm.js gives it: one piece of data.
        paste: (text) => editor.input(text),
        // The commands that went out until now.
        commands: async () => {
            await new Promise(setImmediate);
            return commands;
        },
        // One key after the other. Each key is one character or one escape sequence.
        type: (...keys) => keys.flatMap((key) => key.startsWith('\x1b') ? [key] : [...key])
            .forEach((key) => editor.input(key)),
        resize: (cols) => {
            term.resize(cols, rows);
            editor.redraw();
        },
        // The rows of the screen, without the spaces and the empty rows at the end, because nobody
        // can see them. The mark | shows the cursor.
        screen: async () => {
            await new Promise((done) => term.write('', done));
            const { active } = term.buffer;
            const lines = [];
            for (let y = 0; y < term.rows; y++) {
                const row = active.getLine(active.baseY + y).translateToString(false);
                const x = active.cursorX;
                lines.push(y === active.cursorY ? row.slice(0, x) + '|' + row.slice(x).trimEnd() : row.trimEnd());
            }
            while (lines.length > 0 && lines[lines.length - 1] === '') {
                lines.pop();
            }
            return lines;
        }
    };
}

test('typed text shows after the prompt, and Left moves the cursor into it', async () => {
    const page = openPage();
    assert.deepEqual(await page.screen(), ['osgi> |']);
    page.type('lb');
    assert.deepEqual(await page.screen(), ['osgi> lb|']);
    page.type(LEFT, 's');
    assert.deepEqual(await page.screen(), ['osgi> ls|b']);
});

test('a line that fills the last column puts the cursor on the next row', async () => {
    const page = openPage({ cols: 10 });
    page.type('abc');
    assert.deepEqual(await page.screen(), ['osgi> abc|']);
    page.type('d');
    assert.deepEqual(await page.screen(), ['osgi> abcd', '|']);
    page.type('e');
    assert.deepEqual(await page.screen(), ['osgi> abcd', 'e|']);
});

test('the cursor moves across the right edge in both directions', async () => {
    const page = openPage({ cols: 10 });
    page.type('abcdefgh', HOME);
    assert.deepEqual(await page.screen(), ['osgi> |abcd', 'efgh']);
    page.type(RIGHT, RIGHT, RIGHT, RIGHT);
    assert.deepEqual(await page.screen(), ['osgi> abcd', '|efgh']);
    page.type(LEFT);
    assert.deepEqual(await page.screen(), ['osgi> abc|d', 'efgh']);
    page.type(END);
    assert.deepEqual(await page.screen(), ['osgi> abcd', 'efgh|']);
});

test('text that goes into a wrapped line moves the text after it to the next rows', async () => {
    const page = openPage({ cols: 10 });
    page.type('abcdefghijklmn', HOME, 'X');
    assert.deepEqual(await page.screen(), ['osgi> X|abc', 'defghijklm', 'n']);
});

test('a line that becomes shorter leaves no text on the rows below', async () => {
    const page = openPage({ cols: 10 });
    page.type('abcde', BACKSPACE, BACKSPACE);
    assert.deepEqual(await page.screen(), ['osgi> abc|']);
    page.type('defgh', HOME, DELETE, DELETE, DELETE, DELETE);
    assert.deepEqual(await page.screen(), ['osgi> |efgh']);
});

test('a line that wraps on the last row of the screen moves the screen up', async () => {
    const page = openPage({ cols: 10, rows: 2 });
    page.type('abcdefghijklmnopq');
    assert.deepEqual(await page.screen(), ['efghijklmn', 'opq|']);
});

test('after a change of the width, a redraw wraps the line at the new right edge', async () => {
    const page = openPage({ cols: 10 });
    page.type('abcdefgh');
    page.resize(12);
    assert.deepEqual(await page.screen(), ['osgi> abcdef', 'gh|']);
    page.resize(10);
    assert.deepEqual(await page.screen(), ['osgi> abcd', 'efgh|']);
});

test('each form of the cursor keys, Home, End and Backspace works', async () => {
    const page = openPage();
    page.type('bc', '\x1bOD', '\x1bOD', 'a', '\x1bOC', '\x1bOF', 'd', '\x1bOH', '1', '\x1b[4~', '2', '\x1b[1~', '\b', '0');
    assert.deepEqual(await page.screen(), ['osgi> 0|1abcd2']);
});

test('keys that the line editor does not use change nothing', async () => {
    const page = openPage();
    page.type('ss', '\x1b[15~', '\x1b[5~', ESC, '\x00', '\x07');
    assert.deepEqual(await page.screen(), ['osgi> ss|']);
    page.type(RIGHT, DELETE);
    assert.deepEqual(await page.screen(), ['osgi> ss|']);
    page.type(HOME, LEFT, BACKSPACE);
    assert.deepEqual(await page.screen(), ['osgi> |ss']);
});

test('Ctrl+C clears the input line, and Up starts at the newest command again', async () => {
    const page = await openPageAfter('ss', 'lb');
    page.type(UP, UP, CTRL_C);
    assert.deepEqual(await page.screen(), ['osgi> |']);
    page.type(UP);
    assert.deepEqual(await page.screen(), ['osgi> lb|']);
});

// ---- Output, Clear and read-only pages ------------------------------------------------------

test('output shows above the input line, and the input line stays as it is', async () => {
    const page = openPage({ cols: 10 });
    page.type('abcdefgh', LEFT, LEFT, LEFT, LEFT, LEFT);
    page.output('one');
    page.output('two');
    assert.deepEqual(await page.screen(), ['one', 'two', 'osgi> abc|d', 'efgh']);
});

test('Clear and Ctrl+L remove the output and keep the input line', async () => {
    for (const clear of [(page) => page.clearScreen(), (page) => page.type(CTRL_L)]) {
        const page = openPage();
        page.output('one');
        page.type('ss', LEFT);
        assert.deepEqual(await page.screen(), ['one', 'osgi> s|s']);
        clear(page);
        assert.deepEqual(await page.screen(), ['osgi> s|s']);
    }
});

test('a page that closes its input line shows output only', async () => {
    const page = openPage();
    page.output('one');
    page.type('ss');
    page.close();
    assert.deepEqual(await page.screen(), ['one', '|']);
    page.type('lb', ENTER);
    page.output('two');
    assert.deepEqual(await page.screen(), ['one', 'two', '|']);
    assert.deepEqual(await page.commands(), []);
});

test('a read-only page has no prompt and ignores the keys', async () => {
    const page = openPage({ readOnly: true });
    page.type('lb', ENTER);
    page.paste('ss\rlb');
    page.output('one');
    assert.deepEqual(await page.screen(), ['one', '|']);
    page.clearScreen();
    page.output('two');
    assert.deepEqual(await page.screen(), ['two', '|']);
    assert.deepEqual(await page.commands(), []);
});

// ---- Commands -------------------------------------------------------------------------------

test('Enter sends the full line, also with the cursor inside it, and gives an empty line', async () => {
    const page = openPage();
    page.type('lb -s', LEFT, LEFT, ENTER);
    assert.deepEqual(await page.commands(), ['lb -s']);
    assert.deepEqual(await page.screen(), ['osgi> |']);
});

test('Enter on a blank line sends nothing and shows one more prompt, as a console does', async () => {
    const page = openPage();
    page.type(ENTER, '  ', ENTER);
    assert.deepEqual(await page.commands(), []);
    assert.deepEqual(await page.screen(), ['osgi>', 'osgi>', 'osgi> |']);
});

// ---- History --------------------------------------------------------------------------------

// A page that ran these commands.
async function openPageAfter(...lines) {
    const page = openPage();
    for (const line of lines) {
        page.type(line, ENTER);
        await page.commands();
    }
    return page;
}

test('Up and Down move through the commands, and stop at the oldest one', async () => {
    const page = await openPageAfter('ss', 'lb');
    page.type(UP);
    assert.deepEqual(await page.screen(), ['osgi> lb|']);
    page.type(UP, UP, UP);
    assert.deepEqual(await page.screen(), ['osgi> ss|']);
    page.type(DOWN);
    assert.deepEqual(await page.screen(), ['osgi> lb|']);
});

test('the other form of Up and Down works too', async () => {
    const page = await openPageAfter('ss', 'lb');
    page.type('\x1bOA', '\x1bOA');
    assert.deepEqual(await page.screen(), ['osgi> ss|']);
    page.type('\x1bOB');
    assert.deepEqual(await page.screen(), ['osgi> lb|']);
});

test('Down after the newest command gives the draft back', async () => {
    const page = await openPageAfter('ss', 'lb');
    page.type('scr:li', UP, UP, DOWN, DOWN);
    assert.deepEqual(await page.screen(), ['osgi> scr:li|']);
    page.type(DOWN, 's');
    assert.deepEqual(await page.screen(), ['osgi> scr:lis|']);
});

test('a changed line of the history runs, and the old command stays in the history', async () => {
    const page = await openPageAfter('ss', 'lb');
    page.type(UP, UP, ' -s', ENTER);
    assert.deepEqual(await page.commands(), ['ss', 'lb', 'ss -s']);
    page.type(UP, UP, UP);
    assert.deepEqual(await page.screen(), ['osgi> ss|']);
});

test('the same command two times in sequence is one entry of the history', async () => {
    const page = await openPageAfter('ss', 'lb', 'lb');
    page.type(UP, UP);
    assert.deepEqual(await page.screen(), ['osgi> ss|']);
});

test('the history stays in the storage of the tab, and the next page has it', async () => {
    const first = await openPageAfter('ss', 'lb');
    const next = openPage({ history: first.stored.history });
    next.type(UP, UP);
    assert.deepEqual(await next.screen(), ['osgi> ss|']);
});

test('the history keeps the newest 200 commands', async () => {
    const old = Array.from({ length: 200 }, (_, i) => 'old' + (i + 1));
    const page = openPage({ history: JSON.stringify(old) });
    page.type('new', ENTER);
    await page.commands();
    const kept = JSON.parse(page.stored.history);
    assert.equal(kept.length, 200);
    assert.equal(kept[0], 'old2');
    assert.equal(kept[199], 'new');
});

test('a stored history that is not a list gives an empty history', async () => {
    for (const history of ['{bad', '{"a":1}', '"lb"', 'null', '']) {
        const page = openPage({ history });
        page.type('ss', UP);
        assert.deepEqual(await page.screen(), ['osgi> ss|'], history);
    }
});

test('without a storage, the history works for this page', async () => {
    const page = openPage({ storage: false });
    page.type('ss', ENTER);
    assert.deepEqual(await page.commands(), ['ss']);
    page.type(UP);
    assert.deepEqual(await page.screen(), ['osgi> ss|']);
});

// ---- Paste ----------------------------------------------------------------------------------

test('a paste of one line goes into the input line at the cursor and does not run', async () => {
    const page = openPage();
    page.type('lb  -s', LEFT, LEFT, LEFT);
    page.paste('terminal');
    assert.deepEqual(await page.screen(), ['osgi> lb terminal| -s']);
    assert.deepEqual(await page.commands(), []);
});

test('a line break at the end of a pasted line does not run it', async () => {
    for (const text of ['ss\r', 'ss\n', '\r\nss\r\n']) {
        const page = openPage();
        page.paste(text);
        assert.deepEqual(await page.screen(), ['osgi> ss|'], JSON.stringify(text));
        assert.deepEqual(await page.commands(), []);
    }
});

test('a bracketed paste goes in without its marks', async () => {
    const page = openPage();
    page.paste('\x1b[200~ss\x1b[201~');
    assert.deepEqual(await page.screen(), ['osgi> ss|']);
});

// The key table of the line editor is an object, and each object has members with these names.
test('a paste of a word such as constructor goes in, and is not a key', async () => {
    for (const text of ['constructor', 'toString', 'valueOf', 'hasOwnProperty', '__proto__']) {
        const page = openPage();
        page.paste(text);
        assert.deepEqual(await page.screen(), ['osgi> ' + text + '|']);
    }
});

test('a tab in a paste becomes a space, and other control characters go away', async () => {
    const page = openPage();
    page.paste('lb\tter\x00minal\x7f');
    assert.deepEqual(await page.screen(), ['osgi> lb terminal|']);
    const more = openPage();
    more.paste('lb\tterminal\rss\t-s\x07');
    more.type(ENTER);
    assert.deepEqual(await more.commands(), ['lb terminal', 'ss -s']);
});

test('a paste of more lines asks one time, and Enter runs the lines in order', async () => {
    const page = openPage({ cols: 60 });
    page.paste('ss\r\n\r\n  \nlb\rscr:list');
    assert.deepEqual(await page.screen(), ['[paste: 3 lines. Enter = run all, Esc = cancel]', 'osgi> |']);
    assert.deepEqual(await page.commands(), []);
    page.type(ENTER);
    assert.deepEqual(await page.commands(), ['ss', 'lb', 'scr:list']);
    page.type(UP, UP);
    assert.deepEqual((await page.screen()).at(-1), 'osgi> lb|');
});

test('Esc cancels a paste of more lines, and the input line stays', async () => {
    const page = openPage({ cols: 60 });
    page.type('abc', LEFT);
    page.paste('ss\rlb');
    page.type(ESC);
    assert.deepEqual((await page.screen()).slice(1), ['[paste canceled]', 'osgi> ab|c']);
    page.type(ENTER);
    assert.deepEqual(await page.commands(), ['abc']);
});

test('until Enter or Esc, a paste of more lines ignores the other keys', async () => {
    const page = openPage({ cols: 60 });
    page.paste('ss\rlb');
    page.type('x', UP, BACKSPACE, CTRL_C);
    page.paste('three');
    assert.deepEqual((await page.screen()).at(-1), 'osgi> |');
    page.type(ENTER);
    assert.deepEqual(await page.commands(), ['ss', 'lb']);
});

test('a command waits until the request before it completes', async () => {
    const waiting = [];
    const page = openPage({ answer: () => new Promise((done) => waiting.push(done)) });
    page.paste('ss\rlb');
    page.type(ENTER, 'last', ENTER);
    assert.deepEqual(await page.commands(), ['ss']);
    waiting.shift()(true);
    assert.deepEqual(await page.commands(), ['ss', 'lb']);
    waiting.shift()(true);
    assert.deepEqual(await page.commands(), ['ss', 'lb', 'last']);
});

test('after a failed request, the other lines of the same paste do not go', async () => {
    const page = openPage({ answer: (line) => line !== 'lb' });
    page.paste('ss\rlb\rscr:list');
    page.type(ENTER, 'last', ENTER);
    assert.deepEqual(await page.commands(), ['ss', 'lb', 'last']);
    page.type(UP, UP);
    assert.deepEqual((await page.screen()).at(-1), 'osgi> lb|');
});

// ---- Settings: theme and font ---------------------------------------------------------------

// The settings of a page. The browser has this text in its storage from an earlier page.
function openSettings(text = null) {
    const stored = { text };
    const settings = createSettings({
        load: () => stored.text,
        save: (value) => { stored.text = value; }
    });
    return { settings, stored };
}

// The names of the selected theme and font, and the font size.
function selected(settings) {
    return [settings.theme().name, settings.font().name, settings.fontSize()];
}

test('without stored settings, the page has the theme Dark and the default font with 15 px', () => {
    const { settings } = openSettings();
    assert.deepEqual(selected(settings), ['dark', 'default', 15]);
});

// The names in this test are in the browsers of the users. Do not change or remove one. A new
// theme or font needs no new line here.
test('settings that a user stored before are still valid', () => {
    const page = (theme, fontFamily, fontSize) =>
        selected(openSettings(JSON.stringify({ theme, fontFamily, fontSize })).settings);
    for (const theme of ['dark', 'light', 'contrast', 'solarized']) {
        assert.deepEqual(page(theme, 'menlo', 12), [theme, 'menlo', 12]);
    }
    for (const font of ['default', 'menlo', 'consolas', 'dejavu', 'courier']) {
        assert.deepEqual(page('light', font, 12), ['light', font, 12]);
    }
});

test('a stored value that is not valid falls back alone', () => {
    const page = (change) => selected(openSettings(JSON.stringify(
        { theme: 'light', fontFamily: 'menlo', fontSize: 12, ...change })).settings);
    // constructor is a name that each JavaScript object has.
    for (const bad of ['x', '', 'Light', 'constructor', 1, true, null, undefined, ['dark'], {}]) {
        assert.deepEqual(page({ theme: bad }), ['dark', 'menlo', 12]);
        assert.deepEqual(page({ fontFamily: bad }), ['light', 'default', 12]);
    }
    for (const bad of [9, 25, 999, 0, -12, 12.5, '12', '', true, null, undefined, [12], {}]) {
        assert.deepEqual(page({ fontSize: bad }), ['light', 'menlo', 15]);
    }
});

test('a stored text that is not readable gives the default settings', () => {
    for (const text of ['{bad', '', 'null', '5', '"light"', '[]', '["light"]']) {
        assert.deepEqual(selected(openSettings(text).settings), ['dark', 'default', 15]);
    }
});

test('each change goes into the storage at once, and the next page has it', () => {
    const { settings, stored } = openSettings();
    for (const [change, expected] of [
        [() => settings.setTheme('solarized'), ['solarized', 'default', 15]],
        [() => settings.setFont('courier'), ['solarized', 'courier', 15]],
        [() => settings.resize(1), ['solarized', 'courier', 16]]
    ]) {
        assert.equal(change(), true);
        assert.deepEqual(selected(settings), expected);
        assert.deepEqual(selected(openSettings(stored.text).settings), expected);
    }
    assert.deepEqual(JSON.parse(stored.text), { theme: 'solarized', fontFamily: 'courier', fontSize: 16 });
});

test('the font size stops at 10 px and at 24 px', () => {
    const { settings, stored } = openSettings('{"fontSize":23}');
    assert.equal(settings.resize(1), true);
    assert.equal(settings.resize(1), false);
    assert.equal(settings.fontSize(), 24);
    assert.equal(openSettings(stored.text).settings.fontSize(), 24);

    const small = openSettings('{"fontSize":11}');
    assert.equal(small.settings.resize(-1), true);
    assert.equal(small.settings.resize(-1), false);
    assert.equal(small.settings.fontSize(), 10);
    assert.equal(openSettings(small.stored.text).settings.fontSize(), 10);
});

test('a name that is not in the list changes nothing', () => {
    const text = '{"theme":"light","fontFamily":"menlo","fontSize":12}';
    const { settings, stored } = openSettings(text);
    assert.equal(settings.setTheme('constructor'), false);
    assert.equal(settings.setFont(''), false);
    assert.deepEqual(selected(settings), ['light', 'menlo', 12]);
    assert.equal(stored.text, text);
});

test('without a storage, the settings work for this page', () => {
    const refuse = () => { throw new Error('no access'); }; // a browser can refuse the storage
    const settings = createSettings({ load: refuse, save: refuse });
    assert.deepEqual(selected(settings), ['dark', 'default', 15]);
    assert.equal(settings.setTheme('light'), true);
    assert.equal(settings.resize(-1), true);
    assert.deepEqual(selected(settings), ['light', 'default', 14]);
});

test('the page can select each theme and each font of the lists, and each has its own text', () => {
    const { settings } = openSettings();
    for (const theme of settings.themes) {
        assert.equal(settings.setTheme(theme.name), true);
        assert.equal(settings.theme(), theme);
    }
    for (const font of settings.fonts) {
        assert.equal(settings.setFont(font.name), true);
        assert.equal(settings.font(), font);
    }
    for (const list of [settings.themes, settings.fonts]) {
        assert.ok(list.length > 0);
        assert.ok(list.every((entry) => entry.label.trim().length > 0));
        assert.equal(new Set(list.map((entry) => entry.label)).size, list.length);
    }
});

// The contrast of two colors, as WCAG 2 defines it: from 1 (the same color) to 21.
function contrast(...colors) {
    const [dark, light] = colors.map((color) => {
        const [r, g, b] = color.match(/^#(..)(..)(..)$/).slice(1).map((hex) => {
            const value = parseInt(hex, 16) / 255;
            return value <= 0.04045 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4;
        });
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }).sort((a, b) => a - b);
    return (light + 0.05) / (dark + 0.05);
}

// Dark keeps the red of xterm.js on purpose, because it is the look before themes existed.
test('the red of an error line is readable in each theme except Dark', () => {
    assert.equal(contrast('#000000', '#ffffff').toFixed(2), '21.00');
    assert.equal(contrast('#ffffff', '#777777').toFixed(2), '4.48'); // a known gray below the limit
    for (const { name, colors } of openSettings().settings.themes) {
        if (name !== 'dark') {
            const value = contrast(colors.red, colors.background);
            assert.ok(value >= 4.5, name + ': ' + value.toFixed(2) + ':1');
        }
    }
});
