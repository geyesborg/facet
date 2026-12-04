#!/usr/bin/env python3
"""Validate meshdump captures: parse sections.bin + statetable.bin and check
structural invariants (vertex byte counts % 28, sane ids, no holes in the
light arrays). Read-only analysis tool for the GPU mesher harness."""
import struct
import sys
import os

D = sys.argv[1] if len(sys.argv) > 1 else "build/meshdump"


def u32(b, o):
    return struct.unpack_from(">i", b, o)[0], o + 4


def parse_sections(path):
    data = open(path, "rb").read()
    magic, o = u32(data, 0)
    assert magic == 0x4D534331, hex(magic)
    sections = []
    while o < len(data):
        ox, o = u32(data, o)
        oy, o = u32(data, o)
        oz, o = u32(data, o)
        n = 18 * 18 * 18
        raw = struct.unpack_from(">%di" % n, data, o); o += 4 * n
        light = struct.unpack_from(">%di" % n, data, o); o += 4 * n
        ao = struct.unpack_from(">%df" % n, data, o); o += 4 * n
        biome = data[o:o + 324]; o += 324
        res = struct.unpack_from(">4096i", data, o); o += 4 * 4096
        nti, o = u32(data, o)
        tints = {}
        for _ in range(nti):
            tc, o = u32(data, o)
            tt, o = u32(data, o)
            tm, o = u32(data, o)
            tints[(tc, tt)] = tm
        layers = []
        for _ in range(4):
            ln, o = u32(data, o)
            layers.append(data[o:o + ln]); o += ln
        sections.append(dict(pos=(ox, oy, oz), raw=raw, light=light, ao=ao,
                             biome=biome, res=res, layers=layers, tints=tints))
    return sections


def parse_table(path):
    data = open(path, "rb").read()
    magic, o = u32(data, 0)
    assert magic == 0x4D535431, hex(magic)
    raw_states = {}
    models = {}
    while o < len(data):
        kind, o = u32(data, o)
        if kind == 1:
            vals = struct.unpack_from(">12i", data, o)
            sid = vals[0]; o += 48
            aof = struct.unpack_from("<f", data, o)[0]
            # layout: id, rendertype, mask, inv, opaque, full, te, float ao, opacity, lightvalue, offsettype, cullO, cullD
            # careful: written order is id, rt, mask, inv, opq, full, te, FLOAT ao, opacity, lv, offset, shouldO, doesO
            o += 0  # reparse properly below
            # We wrote: int id; int rt; int mask; int inv; int opq; int full; int te; float ao; int opacity; int lv; int offset; int should; int does
            # = 12 ints + 1 float = 13 x 4 bytes after kind
            o -= 48
            fields = struct.unpack_from(">7i f 5i", data, o)
            o += 52
            slen, o = u32(data, o)
            cls = data[o:o + slen].decode(); o += slen
            slen, o = u32(data, o)
            reg = data[o:o + slen].decode(); o += slen
            raw_states[vals[0]] = dict(cls=cls, reg=reg)
        elif kind == 2:
            rid, o = u32(data, o)
            ao_flag, o = u32(data, o)
            slen, o = u32(data, o)
            cls = data[o:o + slen].decode(); o += slen
            total_q = 0
            for f in range(7):
                nq, o = u32(data, o)
                for _ in range(nq):
                    total_q += 1
                    dlen, o = u32(data, o)
                    face, o = u32(data, o)
                    tint, o = u32(data, o)
                    shade, o = u32(data, o)
                    slen, o = u32(data, o)
                    o += slen  # quad class name
                    nelem, o = u32(data, o)
                    o += 16 * nelem
                    o += 4 * dlen
            models[rid] = dict(cls=cls, quads=total_q)
        else:
            raise AssertionError("bad kind %d at %d" % (kind, o))
    return raw_states, models


def main():
    sp = os.path.join(D, "sections.bin")
    tp = os.path.join(D, "statetable.bin")
    if not os.path.exists(sp):
        print("no sections.bin yet")
        return
    secs = parse_sections(sp)
    print("sections:", len(secs))
    bad28 = 0
    empty_light = 0
    total_bytes = [0, 0, 0, 0]
    res_ids = set()
    raw_ids = set()
    for s in secs:
        for li, lb in enumerate(s["layers"]):
            total_bytes[li] += len(lb)
            if len(lb) % 28 != 0:
                bad28 += 1
                print("BAD len%28:", s["pos"], li, len(lb))
        if -1 in s["light"]:
            empty_light += 1
        res_ids.update(r for r in s["res"] if r != 0)
        raw_ids.update(s["raw"])
    print("layer vertex bytes:", total_bytes, "= %d verts" % (sum(total_bytes) // 28))
    print("sections with light holes:", empty_light)
    print("distinct raw state ids:", len(raw_ids), "distinct resolved ids:", len(res_ids))
    if os.path.exists(tp):
        raw_states, models = parse_table(tp)
        print("table: raw facts", len(raw_states), "models", len(models))
        print("total quads across models:", sum(m["quads"] for m in models.values()))
        missing = raw_ids - set(raw_states)
        print("raw ids missing facts:", len(missing))
        missingm = res_ids - set(models)
        print("resolved ids missing models:", len(missingm), sorted(missingm)[:8])


main()
