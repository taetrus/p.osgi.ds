/*
 * Tests of src/main/resources/sbom-page.js with the test runner of Node. No packages and no browser.
 * Run from the root of the repository:
 *
 *     node --test tools/sbom/src/test/js/sbom-page.test.js
 *
 * The Java class ViewTest examines the data of the page. These tests examine what the page shows for the data.
 */
'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { status, numbers, select, warning, acceptance, faultAddress } = require('../../main/resources/sbom-page.js');

const KNOWN = { identifier: 'GHSA-1 (CVE-1)', summary: 'text', accepted: null };
const ACCEPTED = { identifier: 'GHSA-2 (CVE-2)', summary: 'text', accepted: { reason: 'why', reviewDate: '2027-06-30' } };

function library(name, fields) {
    return { name, version: '1.0', license: 'MIT', inside: null, own: false, notChecked: null, faults: [], ...fields };
}

const LIBRARIES = [
    library('com.example.own', { own: true }),
    library('zlib', { faults: [ACCEPTED] }),
    library('jetty-http', { inside: 'org.example.http', version: '9.4.58', license: 'Apache-2.0 OR EPL-1.0' }),
    library('logback', { faults: [ACCEPTED, KNOWN] }),
    library('cookies', { inside: 'org.example.console', license: null, notChecked: 'We found no npm package.' }),
    library('encoder', { license: 'indeterminate' }),
    library('asm', { faults: [ACCEPTED, ACCEPTED] })
];

const names = (show, search = '') => select(LIBRARIES, show, search).map(entry => entry.name);

test('the status of a library tells its known faults first', () => {
    const text = name => status(LIBRARIES.find(entry => entry.name === name)).text;
    assert.equal(text('logback'), '1 known fault, 1 accepted fault');
    assert.equal(text('asm'), '2 accepted faults');
    assert.equal(text('zlib'), '1 accepted fault');
    assert.equal(text('jetty-http'), 'No known fault');
});

// The scanner does not examine these two, so "No known fault" would be wrong.
test('a library that is not checked and our own bundle do not look like a library without a fault', () => {
    assert.deepEqual(status(LIBRARIES[4]), { kind: 'not-checked', text: 'Not checked' });
    assert.deepEqual(status(LIBRARIES[0]), { kind: 'own', text: 'Our own bundle' });
});

test('the numbers of a product are the numbers of the scan report', () => {
    assert.equal(numbers({ libraries: LIBRARIES }),
        'known faults: 1, accepted faults: 4, examined libraries: 5, not checked: 1');
});

test('the libraries with the most serious state come first', () => {
    assert.deepEqual(names('all'),
        ['logback', 'asm', 'zlib', 'com.example.own', 'cookies', 'encoder', 'jetty-http']);
});

test('each filter shows its libraries', () => {
    assert.deepEqual(names('known'), ['logback']);
    assert.deepEqual(names('accepted'), ['logback', 'asm', 'zlib']);
    assert.deepEqual(names('not-checked'), ['cookies']);
    assert.deepEqual(names('license'), ['cookies', 'encoder']);
    assert.deepEqual(names('hidden'), ['cookies', 'jetty-http']);
    assert.deepEqual(names('own'), ['com.example.own']);
});

test('the search finds a name, a version, a license, a bundle and a CVE number', () => {
    assert.deepEqual(names('all', ' JETTY '), ['jetty-http']);
    assert.deepEqual(names('all', '9.4.58'), ['jetty-http']);
    assert.deepEqual(names('all', 'apache'), ['jetty-http']);
    assert.deepEqual(names('all', 'example.console'), ['cookies']);
    assert.deepEqual(names('all', 'cve-1'), ['logback']);
    assert.deepEqual(names('accepted', 'jetty'), []);
});

const DAY = '2027-01-01';
const data = (faultDataDate, ...faults) => ({
    faultDataDate, maximumAgeInDays: 45, products: [{ libraries: [library('a', { faults })] }, { libraries: [library('a', { faults })] }]
});

test('a new page has no warning', () => {
    assert.equal(warning(data('2026-12-31', ACCEPTED, KNOWN), DAY), null);
    assert.equal(warning(data('2027-01-02'), DAY), null); // it can already be tomorrow in the time zone of the server
});

// 2026-11-17 is 45 days before 2027-01-01. The limit is the same as in the report of scan.
test('fault data that is more than 45 days old gives a warning', () => {
    assert.equal(warning(data('2026-11-17'), DAY), null);
    assert.equal(warning(data('2026-11-16'), DAY),
        'This page is old. Make it again. The fault data is 46 days old, so newer known faults are missing.');
});

// An acceptance ends at the start of its review date. Both products have the same fault, so it counts one time.
test('a review date that is over gives a warning', () => {
    assert.equal(warning(data('2027-06-29', ACCEPTED), '2027-06-29'), null);
    assert.equal(warning(data('2027-06-29', ACCEPTED), '2027-06-30'),
        'This page is old. Make it again. The review date of 1 accepted fault is over.');
});

test('one warning tells both reasons', () => {
    assert.equal(warning(data('2026-12-31', ACCEPTED), '2027-08-31'), 'This page is old. Make it again. '
        + 'The fault data is 243 days old, so newer known faults are missing. The review date of 1 accepted fault is over.');
});

test('an unknown date of the fault data gives a warning', () => {
    assert.equal(warning(data(null), DAY), 'The date of the fault data is unknown, so newer known faults can be missing.');
});

test('an accepted fault tells when its acceptance ends', () => {
    assert.equal(acceptance(ACCEPTED.accepted, '2027-06-29'), 'Accepted until 2027-06-30: why');
    assert.equal(acceptance(ACCEPTED.accepted, '2027-06-30'), 'The acceptance ended on 2027-06-30: why');
});

test('the link of a fault goes to its entry in the public database', () => {
    assert.equal(faultAddress('GHSA-25qh-j22f-pwp8 (CVE-2025-11226)'), 'https://osv.dev/GHSA-25qh-j22f-pwp8');
    assert.equal(faultAddress('GHSA-1, PYSEC-2'), 'https://osv.dev/GHSA-1');
});
