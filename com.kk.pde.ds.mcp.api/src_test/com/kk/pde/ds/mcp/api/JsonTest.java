package com.kk.pde.ds.mcp.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Regression tests for {@link Json}, pinned to the specific defects that the old
 * string-scanning parsers exhibited. Each test names the bug it guards against.
 *
 * <h2>New to unit testing? Read {@code GreetTest} first, then this</h2>
 *
 * <p>
 * Every test here is a <strong>regression test</strong>, and that word carries a
 * specific meaning worth learning early. A regression test is not written while
 * designing a feature — it is written <em>after a bug has been found</em>, and its one
 * job is to make sure that exact bug can never come back. The workflow is:
 * </p>
 * <ol>
 * <li>A bug is reported.</li>
 * <li>You write a test that <strong>fails</strong>, demonstrating the bug. This step is
 * not optional — a test you never saw fail is a test you have not verified. Plenty of
 * "fixes" turn out to have been aimed at the wrong cause, and only a test that went red
 * first and green after can tell you which.</li>
 * <li>You fix the code.</li>
 * <li>The test goes green and stays in the suite forever.</li>
 * </ol>
 *
 * <h3>Why this particular file exists</h3>
 * <p>
 * This project used to parse JSON with two hand-written string scanners that searched
 * for quotes and braces by index arithmetic. They worked on the inputs anyone happened
 * to try, and failed on a long tail of real ones: object-valued arguments got truncated,
 * a key was confused with a value, control characters were emitted unescaped, only the
 * first element of an array was ever read. Those scanners were deleted and replaced with
 * a real recursive-descent parser ({@link Json}).
 * </p>
 * <p>
 * Every test below re-creates one of those failures. Read the section comments — each
 * names the original defect in parentheses. That is the habit to copy: a regression
 * test whose name and comment explain <em>which bug</em> it guards is still useful in
 * three years; one called {@code testParse2} is not, and will eventually be deleted by
 * someone who cannot tell whether it still matters.
 * </p>
 *
 * <h3>New assertions introduced in this file</h3>
 * <ul>
 * <li>{@code assertThrows(SomeException.class, () -> code())} — asserts that code
 * <em>fails</em>, and fails in the specific way you expect.</li>
 * <li>{@code assertInstanceOf(Type.class, value)} — asserts a value's runtime type.</li>
 * </ul>
 *
 * <h3>A Java gotcha you will hit in this file</h3>
 * <p>
 * The expected numbers are written {@code 5L} and {@code 42L}, not {@code 5} and
 * {@code 42}. {@link Json} boxes every whole number as a {@code Long}, and
 * {@code Long.valueOf(5).equals(Integer.valueOf(5))} is <strong>false</strong> — the
 * contract of {@code equals} requires the types to match, so a {@code Long} is never
 * equal to an {@code Integer} however identical they look when printed. Drop the
 * {@code L} and the test fails with the memorably unhelpful message "expected: 5 but
 * was: 5". When a numeric assertion fails on two values that look the same, this is
 * almost always why.
 * </p>
 */
class JsonTest {

	// --- Object-valued fields (old getString truncated "{...}" to a fragment) ---

	/**
	 * The headline bug. When an LLM asked to call a tool, its arguments arrived as a
	 * nested JSON object. The old scanner looked for the {@code "arguments"} key and then
	 * read forward to the next comma or closing brace — which lands in the
	 * <em>middle</em> of a nested object, so the arguments came back as a truncated
	 * fragment ending at {@code "hello world"} and the tool ran with data missing.
	 *
	 * <p>
	 * The fixture is deliberately hostile in three small ways, and each one is aimed at a
	 * specific way the old code failed. The nesting is two levels deep
	 * ({@code function -> arguments -> query}), so a parser that handles one level does
	 * not pass by luck. The value {@code "hello world"} contains a space, which broke
	 * scanners that split on whitespace. And {@code top_k} is a number rather than a
	 * string, so the parser must distinguish JSON types instead of treating everything as
	 * text.
	 * </p>
	 *
	 * <p>
	 * Note the escaping in the input. In Java source, {@code \"} is one double-quote
	 * character, so what the parser actually receives is
	 * {@code {"function":{"name":"document_search",...}}}. Backslash-heavy JSON literals
	 * are hard on the eyes; read them by mentally deleting every backslash.
	 * </p>
	 *
	 * <p>
	 * {@code 5L} rather than {@code 5} — see the class comment above. This is the exact
	 * line where that gotcha bites.
	 * </p>
	 */
	@Test
	void objectFormToolArgumentsAreParsedNotTruncated() {
		Object root = Json.parse("{\"function\":{\"name\":\"document_search\",\"arguments\":{\"query\":\"hello world\",\"top_k\":5}}}");
		Object function = Json.get(root, "function");
		Map<String, Object> args = Json.asObject(Json.get(function, "arguments"));
		assertEquals("hello world", args.get("query"));
		assertEquals(5L, args.get("top_k"));
	}

	/**
	 * The <em>other</em> shape the same field arrives in — and a good lesson in testing
	 * what the world actually sends rather than what the spec implies.
	 *
	 * <p>
	 * The OpenAI tool-calling standard puts the arguments in a JSON <em>string</em> whose
	 * contents are themselves JSON. So the parser has to run twice: once to pull out the
	 * string, once to parse what was inside it. Different providers emit one form or the
	 * other, and the previous test covers the object form, so both are pinned down.
	 * </p>
	 *
	 * <p>
	 * The quadruple backslashes are genuinely painful to read, so here is the decoding.
	 * Java source {@code \\\"} produces the two characters {@code \"} in the actual
	 * string; the parser sees {@code "arguments":"{\"query\":\"x\"}"}, extracts the inner
	 * text {@code {"query":"x"}}, and parses that. Every level of nesting doubles the
	 * backslashes. This is not incidental ugliness — it is precisely the confusion that
	 * made the old hand-rolled scanners get this case wrong.
	 * </p>
	 */
	@Test
	void stringFormArgumentsRoundTripThroughParse() {
		// OpenAI standard: arguments is a JSON *string*.
		Object root = Json.parse("{\"arguments\":\"{\\\"query\\\":\\\"x\\\"}\"}");
		String raw = Json.getString(root, "arguments");
		Map<String, Object> args = Json.asObject(Json.parse(raw));
		assertEquals("x", args.get("query"));
	}

	// --- Key/value discrimination (old getString matched first "name" anywhere) ---

	/**
	 * A one-line test carrying an entire class of bug — and a nice illustration of how a
	 * carefully <em>ordered</em> fixture does the work.
	 *
	 * <p>
	 * The old scanner implemented "get the name field" as "find the first occurrence of
	 * the text {@code "name"} and read what follows". That is not parsing, it is
	 * searching, and it cannot tell a key at the top level from an identically-spelled
	 * key nested inside another object. Given a tool call whose own arguments happened to
	 * include a {@code name} field, it returned the wrong one and the server dispatched
	 * to the wrong tool.
	 * </p>
	 *
	 * <p>
	 * Everything hinges on the field order in the fixture. The <em>nested</em>
	 * {@code name} appears first in the text, and the real top-level one second. A
	 * text-searching implementation therefore finds the wrong one and returns
	 * {@code "x"}; a real parser understands structure and returns {@code "echo"}. Write
	 * the fields the other way round and the broken implementation passes by pure luck.
	 * </p>
	 *
	 * <p>
	 * This is the most transferable idea in the file: when you write a regression test,
	 * construct the input so that the <em>old broken behaviour produces a different
	 * answer from the correct one</em>. If both would return the same value, your test
	 * proves nothing at all.
	 * </p>
	 */
	@Test
	void nameKeyIsNotConfusedWithNameValue() {
		// params.arguments.name="x" must not shadow params.name="echo".
		Object params = Json.parse("{\"arguments\":{\"name\":\"x\"},\"name\":\"echo\"}");
		assertEquals("echo", Json.getString(params, "name"));
	}

	// --- id type preservation (old code embedded id unquoted) ---

	/**
	 * JSON-RPC says a request id may be a number <em>or</em> a string, and the response
	 * must echo it back with the same type. The old code pasted the id into the response
	 * text without remembering which it was, so a numeric id could come back quoted (or
	 * worse — see {@code idInjectionAttemptIsNeutralized} below).
	 *
	 * <p>
	 * Two assertions, checking two different stages. The first confirms the value parsed
	 * <em>in</em> as a {@code Long}; the second confirms it serializes back <em>out</em>
	 * as bare {@code 42} with no quotes. Checking only the parse would miss a bug that
	 * lives entirely in the writing half, which is where this one actually lived.
	 * </p>
	 */
	@Test
	void numericIdStaysIntegral() {
		Object root = Json.parse("{\"id\":42}");
		assertEquals(42L, Json.get(root, "id"));
		assertEquals("42", Json.stringify(Json.get(root, "id")));
	}

	/**
	 * The matching half of the test above: a string id must come back <em>with</em> its
	 * quotes.
	 *
	 * <p>
	 * Tests very often come in pairs like this. A single test covering only the numeric
	 * case is satisfied by an implementation that never quotes anything; a single test
	 * covering only strings is satisfied by one that always quotes. Only both together
	 * pin down "preserve whichever type you were given" — the property that actually
	 * matters.
	 * </p>
	 */
	@Test
	void stringIdSerializesQuoted() {
		Object root = Json.parse("{\"id\":\"abc\"}");
		assertEquals("\"abc\"", Json.stringify(Json.get(root, "id")));
	}

	/**
	 * A <strong>security</strong> test — and the reason the two JSON scanners were
	 * deleted rather than patched.
	 *
	 * <p>
	 * The old code built responses by string concatenation, roughly
	 * {@code "{\"id\":" + id + ",\"result\":..."}. Anyone who could choose the id could
	 * therefore choose part of the response <em>structure</em>, not just its data. The
	 * crafted value here, {@code 1,"result":{"injected":true}}, closes the id field and
	 * opens a sibling field of the attacker's choosing — the same shape of flaw as SQL
	 * injection, and it has the same root cause: assembling a structured format by
	 * gluing strings together instead of letting a serializer encode values.
	 * </p>
	 *
	 * <p>
	 * Two assertions, and the second is the one doing the security work.
	 * {@code assertEquals} pins the exact expected output; {@code assertFalse} then
	 * states the property directly — the unescaped attack sequence must not appear
	 * <em>anywhere</em> in the result. That negative assertion keeps holding even if the
	 * exact escaping style changes later, which the equality assertion would not.
	 * </p>
	 *
	 * <p>
	 * When testing a security fix, always assert what must <em>not</em> happen, not only
	 * what should. And note the message string on the {@code assertFalse}: six months
	 * from now, a bare "expected false but was true" would leave the next reader with no
	 * idea they had just re-opened an injection hole.
	 * </p>
	 */
	@Test
	void idInjectionAttemptIsNeutralized() {
		// A crafted string id must serialize back as a single escaped JSON string,
		// never as raw structure that could inject sibling fields.
		String malicious = "1,\"result\":{\"injected\":true}";
		Object root = Json.parse("{\"id\":\"" + Json.escape(malicious) + "\"}");
		String out = Json.stringify(Json.get(root, "id"));
		assertEquals("\"1,\\\"result\\\":{\\\"injected\\\":true}\"", out);
		assertFalse(out.contains("\"result\":{\"injected\""), "must not emit unescaped structure");
	}

	// --- Control-character escaping (old escape ignored chars < 0x20) ---

	/**
	 * If you open this file in an editor, the {@code original} string on the next line
	 * will look like it contains stray spaces or nothing at all. It does not.
	 *
	 * <p>
	 * It holds <strong>literal control characters</strong> — a NUL byte ({@code 0x00}),
	 * a backspace ({@code 0x08}) and a unit separator ({@code 0x1F}) — typed directly
	 * into the source rather than written as escape sequences. Java permits this: a
	 * string literal may contain any character except a double quote, a backslash, or an
	 * actual line break. These bytes are the whole point of the test, so please do not
	 * "clean up" that line; retyping it will silently destroy the fixture and leave a
	 * test that passes while checking nothing.
	 * </p>
	 * <p>
	 * (This is also why git records this file as binary rather than showing a normal
	 * text diff — the raw bytes make it fail git's is-this-text heuristic. Harmless, but
	 * surprising the first time you see it in a commit.)
	 * </p>
	 *
	 * <p>
	 * The bug: JSON forbids raw characters below {@code 0x20} inside strings, and the old
	 * escape routine handled only the familiar {@code \n}, {@code \t} and {@code \"},
	 * emitting everything else untouched. That produced output which was not valid JSON
	 * at all, so the receiving end rejected the whole message. Content like this reaches
	 * the parser routinely — text extracted from PDFs and OCR output is full of stray
	 * control bytes.
	 * </p>
	 *
	 * <p>
	 * The test's structure is worth copying: it escapes, then parses the result, then
	 * asserts the value that comes back equals what went in. That <strong>round
	 * trip</strong> shape tests the two halves against each other and is far stronger
	 * than asserting the escaped text alone. The two {@code assertTrue} checks then pin
	 * down the specific {@code \\u0000} / {@code \\u001f} encoding, because a round trip
	 * on its own would also pass if the escaper and the parser shared the same wrong
	 * private convention — the receiving end here is a different program, so the wire
	 * format itself has to be right.
	 * </p>
	 */
	@Test
	void controlCharactersRoundTrip() {
		String original = "a bcd\ne";
		String json = "\"" + Json.escape(original) + "\"";
		assertEquals(original, Json.parse(json));
		assertTrue(json.contains("\\u0000"));
		assertTrue(json.contains("\\u001f"));
	}

	/**
	 * The reverse direction: a {@code \\uXXXX} escape arriving in the input must be
	 * decoded into the character it names. Here {@code \\u2014} is an em dash.
	 *
	 * <p>
	 * Non-ASCII text is the classic thing nobody tests until a user complains. LLM
	 * responses are full of em dashes, curly quotes and accented characters, and any of
	 * them will expose a parser that assumes one byte per character. One line, and it
	 * covers a whole category.
	 * </p>
	 */
	@Test
	void unicodeEscapeIsDecoded() {
		assertEquals("—", Json.parse("\"\\u2014\""));
	}

	// --- Arrays / multi-element (old code only read the first array element) ---

	/**
	 * Arrays, and the "more than one" boundary.
	 *
	 * <p>
	 * The old code found the first opening brace in a {@code tool_calls} array and
	 * stopped there.
	 * When a model asked for three tools in one turn, two were silently dropped —
	 * silently being the operative word: no error, no log, just an agent that appeared to
	 * ignore instructions for no reason. Bugs that produce a wrong answer without
	 * producing an error are the expensive ones, and they are exactly what tests are for.
	 * </p>
	 *
	 * <p>
	 * Three elements, not two, and the assertion reads element <em>1</em> (the middle
	 * one, since indexes start at zero) rather than the first or the last. Both choices
	 * are deliberate. Two elements cannot distinguish "handles many" from "handles
	 * exactly two", and checking a middle element catches an implementation that gets the
	 * ends right while mangling what is between them. The ids {@code a}, {@code b},
	 * {@code c} are distinct so a mix-up is immediately visible in the failure message.
	 * </p>
	 *
	 * <p>
	 * Asserting the size as well as the content matters: without the size check, a parser
	 * returning a hundred elements would still pass as long as index 1 happened to be
	 * right.
	 * </p>
	 */
	@Test
	void allToolCallsAreAvailable() {
		Object root = Json.parse("{\"tool_calls\":[{\"id\":\"a\"},{\"id\":\"b\"},{\"id\":\"c\"}]}");
		List<Object> calls = Json.asList(Json.get(root, "tool_calls"));
		assertEquals(3, calls.size());
		assertEquals("b", Json.getString(calls.get(1), "id"));
	}

	// --- General parser correctness ---

	/**
	 * Not a regression test — a straightforward "does the parser handle the language it
	 * claims to" test, covering every JSON scalar type in one pass.
	 *
	 * <p>
	 * One fixture exercises all six: integer, decimal, boolean, null, string, and a
	 * negative number nested inside a second object. Each maps to a different Java type,
	 * and the assertions state which: whole numbers become {@code Long} (hence
	 * {@code 1L}), decimals become {@code Double}, {@code true} becomes
	 * {@code Boolean.TRUE}, and JSON {@code null} becomes Java {@code null}. Those
	 * mappings are a real part of {@link Json}'s contract and every caller depends on
	 * them, so they are worth stating explicitly rather than leaving for someone to
	 * rediscover in a debugger.
	 * </p>
	 *
	 * <p>
	 * {@code assertNull(a.get(3))} is easy to overlook and genuinely important: it
	 * distinguishes "the value is the JSON null" from "the key was missing", which are
	 * different situations that a sloppy parser conflates.
	 * </p>
	 *
	 * <p>
	 * The negative number is there because sign handling is a classic parser bug — the
	 * minus is a separate character that a naive digit-scanner reads straight past,
	 * turning {@code -3} into {@code 3}.
	 * </p>
	 */
	@Test
	void nestedStructuresAndScalars() {
		Object root = Json.parse("{\"a\":[1,2.5,true,null,\"s\"],\"b\":{\"c\":-3}}");
		List<Object> a = Json.asList(Json.get(root, "a"));
		assertEquals(1L, a.get(0));
		assertEquals(2.5, a.get(1));
		assertEquals(Boolean.TRUE, a.get(2));
		assertNull(a.get(3));
		assertEquals("s", a.get(4));
		assertEquals(-3L, Json.get(Json.get(root, "b"), "c"));
	}

	/**
	 * How to assert that code <strong>fails</strong> — the technique most beginners are
	 * missing, and the one that turns "I tested the happy path" into a real test suite.
	 *
	 * <p>
	 * The obvious approach does not work. You cannot write
	 * {@code assertEquals(exception, Json.parse("{\"a\":}"))}, because the call throws
	 * before it can return anything, and the test would simply error out. Instead
	 * {@code assertThrows} takes the expected exception type and a <em>lambda</em> —
	 * {@code () -> Json.parse(...)} — which is a bundle of code that has not run yet.
	 * JUnit runs it inside a try/catch on your behalf, and fails the test if the expected
	 * exception does <em>not</em> arrive.
	 * </p>
	 *
	 * <p>
	 * Naming the specific exception type matters. Asserting bare {@code Exception.class}
	 * would also pass on a {@code NullPointerException} from an unrelated bug three lines
	 * deep — a test that is green for entirely the wrong reason. Demand the exception you
	 * actually expect.
	 * </p>
	 *
	 * <p>
	 * The three inputs cover three distinct ways JSON can be malformed: a missing value,
	 * an unquoted key (valid JavaScript, invalid JSON — a very common real-world mistake),
	 * and a truncated document, which is what a dropped network connection produces. The
	 * last is the one that matters most in this system, since these bytes arrive over
	 * HTTP.
	 * </p>
	 *
	 * <p>
	 * The underlying principle: <strong>failing loudly is a feature, and features get
	 * tested.</strong> A parser that quietly returns half an object on bad input pushes
	 * the failure downstream, where it will surface as something inexplicable.
	 * </p>
	 */
	@Test
	void malformedInputThrows() {
		assertThrows(Json.JsonException.class, () -> Json.parse("{\"a\":}"));
		assertThrows(Json.JsonException.class, () -> Json.parse("{unquoted:1}"));
		assertThrows(Json.JsonException.class, () -> Json.parse("[1,2"));
	}

	/**
	 * The deliberate counterpart to the test above: {@code parseObject} is the
	 * <em>lenient</em> entry point, which returns an empty map instead of throwing.
	 *
	 * <p>
	 * Read the two tests together and they document a design decision rather than just a
	 * behaviour. {@code Json.parse} is strict, for callers that must know the input was
	 * broken. {@code Json.parseObject} is forgiving, for callers reading an optional
	 * field where "absent", "not JSON" and "JSON but not an object" all sensibly mean the
	 * same thing: nothing here. Having both is fine; having one that is accidentally
	 * sometimes each is not, and that is what these tests prevent.
	 * </p>
	 *
	 * <p>
	 * Four inputs, four distinct ways of being unusable — {@code null}, text that is not
	 * JSON at all, valid JSON that is an array rather than an object, and finally a
	 * genuine object to prove the method still does its actual job. That last line is
	 * essential: without it, a method hard-coded to always return an empty map would pass
	 * every other assertion here. Whenever you test that bad input is handled, include
	 * one good input as a control.
	 * </p>
	 *
	 * <p>
	 * {@code assertInstanceOf} checks the runtime type, answering "is this a
	 * {@code Map}?" rather than "does it equal something?". Useful when the exact
	 * contents are beside the point and the shape is what you are asserting.
	 * </p>
	 */
	@Test
	void parseObjectDegradesGracefully() {
		assertTrue(Json.parseObject(null).isEmpty());
		assertTrue(Json.parseObject("not json").isEmpty());
		assertTrue(Json.parseObject("[1,2]").isEmpty());
		assertInstanceOf(Map.class, Json.parseObject("{\"k\":1}"));
	}

	/**
	 * The escape hatch, tested so that it stays an escape hatch.
	 *
	 * <p>
	 * {@code Json.Raw} wraps a string that is already valid JSON and must be spliced into
	 * the output <em>without</em> being escaped. Tool input schemas are the use case: they
	 * are authored as JSON text and would otherwise be emitted as one long quoted string
	 * with every internal quote backslashed.
	 * </p>
	 *
	 * <p>
	 * Notice that this is the exact behaviour {@code idInjectionAttemptIsNeutralized}
	 * exists to forbid. That is not a contradiction — it is the point. Splicing raw text
	 * into JSON is dangerous, so the API makes it possible only when a caller explicitly
	 * wraps a value in {@code Json.Raw} and takes responsibility for it. Everything else
	 * is escaped by default. That is a good shape for any risky capability: available,
	 * but never the accidental path.
	 * </p>
	 *
	 * <p>
	 * The assertion is that input and output are byte-for-byte identical, which is a
	 * precise way of saying "nothing happened to this string on the way through".
	 * </p>
	 */
	@Test
	void rawFragmentIsSplicedVerbatim() {
		String out = Json.stringify(new Json.Raw("{\"type\":\"object\"}"));
		assertEquals("{\"type\":\"object\"}", out);
	}

	/**
	 * A parser that calls itself for each nested value needs a depth limit. Without it, a
	 * body of 100 000 {@code [} characters (100 KB, well below the 1 MB request limit)
	 * ends in a {@code StackOverflowError}, which no caller catches as a parse error.
	 */
	@Test
	void tooDeepNestingIsAParseError() {
		StringBuilder deep = new StringBuilder();
		for (int i = 0; i < 100_000; i++) {
			deep.append('[');
		}

		assertThrows(Json.JsonException.class, () -> Json.parse(deep.toString()));
	}

	@Test
	void moderateNestingStillParses() {
		StringBuilder s = new StringBuilder();
		for (int i = 0; i < 100; i++) s.append('[');
		for (int i = 0; i < 100; i++) s.append(']');

		assertInstanceOf(List.class, Json.parse(s.toString()));
	}

	/** JSON has no size limit for integers. A value above Long.MAX_VALUE is valid JSON. */
	@Test
	void integerAboveLongIsKept() {
		Object id = Json.get(Json.parse("{\"id\":12345678901234567890}"), "id");

		assertEquals("12345678901234567890", Json.stringify(id));
	}

    /** Tool arguments: scalars become text, nested values stay JSON. McpServlet and OpenRouterAgent use it. */
    @Test
    void toStringMapFlattensToolArguments() {
        Map<String, Object> args = Json.parseObject("{\"a\":\"x\",\"n\":2,\"d\":1.5,\"b\":true,\"o\":{\"k\":[1,2]},\"z\":null}");

        Map<String, String> flat = Json.toStringMap(args);

        assertEquals("x", flat.get("a"));
        assertEquals("2", flat.get("n"));
        assertEquals("1.5", flat.get("d"));
        assertEquals("true", flat.get("b"));
        assertEquals("{\"k\":[1,2]}", flat.get("o"));
        assertEquals(null, flat.get("z"));
        assertEquals(0, Json.toStringMap(null).size());
    }
}
