// fixture/mapping.txt is the part of a release build's mapping that fixture/trace.txt touches;
// fixture/expected.txt is what R8's own retrace (9.2.14, the version that wrote the mapping) makes
// of the trace with it. Run with `npm test`.

import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import { fileURLToPath } from "node:url";
import { parseMapping } from "../src/mapping.js";
import { retrace } from "../src/retrace.js";
import { headerSize, linesLookup, parseHeader, readLines, shardLookup, shardsOf, wantedKeys } from "../src/shards.js";

const fixture = (name) => readFileSync(new URL(`fixture/${name}`, import.meta.url), "utf8");
const classes = parseMapping(fixture("mapping.txt"));
const trace = fixture("trace.txt");
const expected = fixture("expected.txt").trimEnd();

test("retraces as R8 does", async () => {
    const { text } = await retrace(trace, (name) => classes.get(name));
    assert.equal(text.trimEnd(), expected);
});

test("retraces the same from the shard file", async () => {
    const { read, reads } = shardFile(16);
    const { text } = await retrace(trace, shardLookup(read, 16));
    assert.equal(text.trimEnd(), expected);
    // The header first, then each shard the trace needs once
    assert.equal(reads[0], 0);
    assert.equal(new Set(reads).size, reads.length);
});

/** The fixture laid out as a shard file with [shards] shards, and a reader recording its reads. */
function shardFile(shards) {
    const dir = mkdtempSync(join(tmpdir(), "shards-"));
    const file = join(dir, "mapping.bin");
    execFileSync(process.execPath, [fileURLToPath(new URL("../scripts/shard.mjs", import.meta.url)), fileURLToPath(new URL("fixture/mapping.txt", import.meta.url)), file, String(shards)]);
    const bytes = new Uint8Array(readFileSync(file));
    rmSync(dir, { recursive: true });
    const reads = [];
    const read = async (offset, length) => (reads.push(offset), bytes.slice(offset, offset + length));
    return { read, reads };
}

test("knows from the trace alone every line retracing it reads", async () => {
    const wanted = new Set(await wantedKeys(trace));
    const asked = [];
    const lookup = shardLookup(shardFile(64).read, 64);
    await retrace(trace, async (name, method) => {
        asked.push(name);
        if (method !== undefined) asked.push(`${name} ${method}`);
        return lookup(name, method);
    });
    for (const key of asked) assert.ok(wanted.has(key), key);
});

test("retraces the same from lines read in parts", async () => {
    const shards = 64;
    const { read } = shardFile(shards);
    const offsets = parseHeader(await read(0, headerSize(shards)), shards);
    const keys = await wantedKeys(trace);
    const indices = shardsOf(keys, shards);
    const lines = new Map();
    // A few shards at a time, as over several invocations
    for (let i = 0; i < indices.length; i += 5) {
        for (const [key, json] of await readLines(read, offsets, shards, indices.slice(i, i + 5), keys)) lines.set(key, json);
    }
    assert.equal(lines.size, keys.length);
    const { text } = await retrace(trace, linesLookup(lines));
    assert.equal(text.trimEnd(), expected);
});

test("gives the frames of a thread dump under no exception", async () => {
    const { exceptions } = await retrace('"main" prio=5 tid=1 Native\n  at nq5$a.onTransact(SourceFile:458)', (name) => classes.get(name));
    assert.equal(exceptions.length, 1);
    assert.equal(exceptions[0].exception, null);
});

test("reports each exception with its frames", async () => {
    const { exceptions } = await retrace(trace, (name) => classes.get(name));
    assert.equal(exceptions[0].exception, "java.lang.NullPointerException");
    assert.equal(exceptions[0].frames[0].n, "createSubDecor");
    assert.equal(exceptions[0].frames[0].l, 934);
    assert.equal(exceptions[1].cause, true);
    assert.equal(exceptions[3].exception, "okhttp3.internal.proxy.NullProxySelector");
});

test("treats an object's own property names as method names", async () => {
    const { text } = await retrace("java.lang.Error\n\tat qy.constructor(SourceFile:1)", (name) => classes.get(name));
    assert.match(text, /\.constructor\(/);
});

test("names the classes a note after the trace lists, without taking them for exceptions", async () => {
    const lookup = (name) => (name === "a.b" ? { n: "oolong.client.ui.Foo", m: Object.create(null) } : null);
    const note = "java.lang.IllegalStateException: x\n\tat c.d(SourceFile:1)\nLayout nodes not idle: 1\n  depth 3: Measuring (0)\n    Layout class: a.b policy\n    Layout class: z.y";
    const { text, exceptions } = await retrace(note, lookup);
    assert.match(text, /^ {4}Layout class: oolong\.client\.ui\.Foo policy$/m);
    assert.match(text, /^ {4}Layout class: z\.y$/m);
    assert.equal(exceptions.length, 1);
    const wanted = await wantedKeys(note);
    assert.ok(wanted.includes("a.b") && wanted.includes("z.y"));
});

test("leaves an ANR's indented fields alone, though their names are obfuscated classes", async () => {
    const lookup = (name) => (name === "pid" ? { n: "oolong.client.Foo", m: Object.create(null) } : null);
    const log = "events <\n  anr <\n    pid: 26899\n    process: \"\"\n  >\n>\n\tSuppressed: pid: x\n\t\tat c.d(SourceFile:1)";
    const { text, exceptions } = await retrace(log, lookup);
    assert.match(text, /^ {4}pid: 26899$/m);
    assert.match(text, /^\tSuppressed: oolong\.client\.Foo: x$/m);
    assert.deepEqual(exceptions.map((e) => e.exception), ["oolong.client.Foo"]);
    assert.ok(!(await wantedKeys("    pid: 26899")).includes("pid"));
});

test("retraces the measure failures noted after a crash, keeping them out of the crash's exceptions", async () => {
    const lookup = (name) => ({ a: { n: "oolong.client.Foo", m: Object.create(null) }, b: { n: "oolong.client.Bar", m: Object.create(null) } })[name] ?? null;
    const crash = [
        "java.lang.IllegalStateException: layout state is not idle before measure starts",
        "\tat c.d(SourceFile:1)",
        "Layout nodes not idle: 1",
        "  depth 3: LookaheadMeasuring (1)",
        "Measure failures before this: 1",
        "  12 ms before:",
        "    b: boom",
        "    \tat a.e(SourceFile:2)",
        "    Caused by: java.lang.Error",
        "    \tat a.f(SourceFile:3)",
    ].join("\n");
    const { text, exceptions } = await retrace(crash, lookup);
    assert.match(text, /^ {4}oolong\.client\.Bar: boom$/m);
    assert.match(text, /^ {4}\tat oolong\.client\.Foo\.e\(/m);
    assert.deepEqual(exceptions.map((e) => e.exception), ["java.lang.IllegalStateException"]);
    assert.equal(exceptions[0].frames.length, 1);
});
