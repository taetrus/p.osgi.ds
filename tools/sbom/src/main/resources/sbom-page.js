/*
 * The rules of the SBOM page that do not use the DOM. No framework and no build step. The command view puts this file into
 * sbom-page.html, which shows the results. The tests in src/test/js load it in Node with require().
 *
 * A "library" is an entry of the data that SbomPage.java makes. Without the word "accepted", a known fault is here a fault
 * that is not an accepted fault, as in the report of scan.
 */
(function (root) {
    'use strict';

    const known = library => library.faults.filter(fault => !fault.accepted).length;
    const accepted = library => library.faults.filter(fault => fault.accepted).length;
    const examined = library => !library.own && !library.notChecked;

    const FILTERS = {
        'all': () => true,
        'known': library => known(library) > 0,
        'accepted': library => accepted(library) > 0,
        'not-checked': library => library.notChecked,
        // The generator writes "indeterminate" if it does not know the license.
        'license': library => !library.license || library.license.includes('indeterminate'),
        'hidden': library => library.inside,
        'own': library => library.own
    };

    function count(number, word) {
        return number + ' ' + word + (number === 1 ? '' : 's');
    }

    /* The state of one library: a text, and a kind for its color. */
    function status(library) {
        const texts = [];
        if (known(library)) {
            texts.push(count(known(library), 'known fault'));
        }
        if (accepted(library)) {
            texts.push(count(accepted(library), 'accepted fault'));
        }
        if (texts.length) {
            return { kind: known(library) ? 'known' : 'accepted', text: texts.join(', ') };
        }
        // The scanner does not examine these libraries, so the page must not say that they have no fault.
        if (library.notChecked) {
            return { kind: 'not-checked', text: 'Not checked' };
        }
        return library.own ? { kind: 'own', text: 'Our own bundle' } : { kind: 'none', text: 'No known fault' };
    }

    /* The numbers of a product, in the words of the report of scan. */
    function numbers(product) {
        const sum = number => product.libraries.reduce((total, library) => total + Number(number(library)), 0);
        return 'known faults: ' + sum(known) + ', accepted faults: ' + sum(accepted) + ', examined libraries: ' + sum(examined)
            + ', not checked: ' + sum(library => Boolean(library.notChecked));
    }

    /* The libraries for a filter and a search text, with the most serious state first. */
    function select(libraries, filter, search) {
        const text = search.trim().toLowerCase();
        const found = library => [library.name, library.version, library.license, library.inside,
            ...library.faults.map(fault => fault.identifier)].join('\n').toLowerCase().includes(text);
        return libraries.filter(library => FILTERS[filter](library) && found(library)).sort((a, b) =>
            known(b) - known(a) || accepted(b) - accepted(a) || a.name.localeCompare(b.name));
    }

    /* The acceptance ends at the start of the review date. A date is a text in the form 2027-06-30. */
    const isOver = (acceptedFault, today) => today >= acceptedFault.reviewDate;

    function acceptance(acceptedFault, today) {
        return (isOver(acceptedFault, today) ? 'The acceptance ended on ' : 'Accepted until ') + acceptedFault.reviewDate + ': '
            + acceptedFault.reason;
    }

    /*
     * Tells why the page can be wrong on the day on which a person opens it, or null. The page does not change, so without this
     * an old page looks the same as a new page with no known fault.
     */
    function warning(data, today) {
        const reasons = [];
        const age = (Date.parse(today) - Date.parse(data.faultDataDate)) / (24 * 60 * 60 * 1000);
        if (age > data.maximumAgeInDays) {
            reasons.push('The fault data is ' + age + ' days old, so newer known faults are missing.');
        }
        const over = new Set(data.products.flatMap(product => product.libraries).flatMap(library => library.faults)
            .filter(fault => fault.accepted && isOver(fault.accepted, today)).map(fault => fault.identifier));
        if (over.size) {
            reasons.push('The review date of ' + count(over.size, 'accepted fault') + ' is over.');
        }
        if (reasons.length) {
            reasons.unshift('This page is old. Make it again.');
        }
        if (!data.faultDataDate) {
            reasons.push('The date of the fault data is unknown, so newer known faults can be missing.');
        }
        return reasons.join(' ') || null;
    }

    /* The address of a fault in the public database. An identifier is for example "GHSA-1, PYSEC-2 (CVE-3)". */
    function faultAddress(identifier) {
        return 'https://osv.dev/' + encodeURIComponent(identifier.split(/[ ,]/)[0]);
    }

    const api = { status, numbers, select, warning, acceptance, faultAddress };
    if (typeof module === 'object' && module.exports) {
        module.exports = api;
    } else {
        root.SbomPage = api;
    }
})(this);
