"""Typeset text into SVG path data (HarfBuzz shaping, so script joins, kerning and ligatures are right)."""
import uharfbuzz as hb
from fontTools.ttLib import TTFont
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.pens.boundsPen import BoundsPen

_cache = {}

def _load(path, wght):
    key = (path, wght)
    if key not in _cache:
        tt = TTFont(path)
        if wght is not None and "fvar" in tt:
            from fontTools.varLib.instancer import instantiateVariableFont
            tt = instantiateVariableFont(tt, {"wght": wght})
        blob = hb.Blob.from_file_path(path)
        face = hb.Face(blob)
        font = hb.Font(face)
        if wght is not None:
            font.set_variations({"wght": wght})
        _cache[key] = (tt, face, font)
    return _cache[key]

def shape(path, text, size, x0=0.0, y0=0.0, tracking=0.0, wght=None, features=None):
    """Returns (svg path d, (xmin, ymin, xmax, ymax), advance width). y0 is the baseline."""
    tt, face, font = _load(path, wght)
    buf = hb.Buffer()
    buf.add_str(text)
    buf.guess_segment_properties()
    hb.shape(font, buf, features or {"kern": True, "liga": True, "calt": True})
    gs = tt.getGlyphSet()
    order = tt.getGlyphOrder()
    s = size / face.upem
    x = 0.0
    parts = []
    bounds = [None, None, None, None]
    for info, pos in zip(buf.glyph_infos, buf.glyph_positions):
        g = gs[order[info.codepoint]]
        t = (s, 0, 0, -s, x0 + (x + pos.x_offset) * s, y0 - pos.y_offset * s)
        pen = SVGPathPen(gs, ntos=lambda v: f"{v:.2f}".rstrip("0").rstrip("."))
        g.draw(TransformPen(pen, t))
        parts.append(pen.getCommands())
        bp = BoundsPen(gs)
        g.draw(TransformPen(bp, t))
        if bp.bounds:
            b = bp.bounds
            bounds = [min(v for v in (bounds[0], b[0]) if v is not None), min(v for v in (bounds[1], b[1]) if v is not None),
                      max(v for v in (bounds[2], b[2]) if v is not None), max(v for v in (bounds[3], b[3]) if v is not None)]
        x += pos.x_advance + tracking * face.upem
    return " ".join(p for p in parts if p), tuple(bounds), x * s
