#!/usr/bin/env python3
"""Audit HTML presentation copy for structure, density, and cross-slide overlap."""

from __future__ import annotations

import argparse
import json
import re
import sys
from collections import defaultdict
from dataclasses import dataclass, field
from difflib import SequenceMatcher
from html.parser import HTMLParser
from pathlib import Path
from typing import Iterable


IGNORED_CLASSES = {
    "brand-lockup",
    "chapter",
    "slide-footer",
    "slide-id",
    "speaker-notes",
    "source-note",
}
CAPTURE_TAGS = {"h1", "h2", "h3", "h4", "p", "li", "blockquote"}
VOID_TAGS = {"area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr"}
CAPTURE_CLASSES = {
    "eyebrow",
    "lead",
    "title",
    "card-title",
    "prompt-chip",
    "role-question",
    "role-answer",
    "key-row",
    "data-row",
}
SPACE_RE = re.compile(r"\s+")
PUNCT_RE = re.compile(r"[\s\W_]+", re.UNICODE)
LATIN_WORD_RE = re.compile(r"[a-z0-9]+", re.IGNORECASE)
CJK_RE = re.compile(r"[\u3400-\u9fff]")
NUMBER_CLAIM_RE = re.compile(r"(?:\d+(?:\.\d+)?\s*%|\d+(?:\.\d+)?\s*(?:分|倍|天|小时|分钟|人|项|类|维|个))")


@dataclass
class Block:
    tag: str
    classes: tuple[str, ...]
    text: str


@dataclass
class Slide:
    index: int
    title: str
    summary: str
    blocks: list[Block] = field(default_factory=list)
    notes: list[str] = field(default_factory=list)
    sources: list[str] = field(default_factory=list)

    @property
    def headings(self) -> list[str]:
        return [block.text for block in self.blocks if block.tag in {"h1", "h2", "h3", "h4"}]

    @property
    def visible_blocks(self) -> list[str]:
        seen: set[str] = set()
        result: list[str] = []
        for block in self.blocks:
            if set(block.classes) & IGNORED_CLASSES:
                continue
            normalized = normalize(block.text)
            if not normalized or normalized in seen:
                continue
            seen.add(normalized)
            result.append(block.text)
        return result

    @property
    def visible_text(self) -> str:
        return " ".join(self.visible_blocks)


@dataclass
class Capture:
    tag: str
    classes: tuple[str, ...]
    kind: str
    parts: list[str] = field(default_factory=list)


class DeckParser(HTMLParser):
    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.slides: list[Slide] = []
        self.current: Slide | None = None
        self.section_depth = 0
        self.hidden_depth = 0
        self.captures: list[Capture] = []
        self.open_elements: list[tuple[str, tuple[str, ...]]] = []

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        attributes = {key: value or "" for key, value in attrs}
        classes = tuple(attributes.get("class", "").split())

        if tag in {"script", "style", "template"}:
            self.hidden_depth += 1

        if tag == "section" and "slide" in classes and self.current is None:
            self.current = Slide(
                index=len(self.slides) + 1,
                title=clean(attributes.get("data-title", "")),
                summary=clean(attributes.get("data-summary", "")),
            )
            self.slides.append(self.current)
            self.section_depth = 1
        elif tag == "section" and self.current is not None:
            self.section_depth += 1

        ancestor_classes = {name for _, values in self.open_elements for name in values}
        inside_ignored = bool(ancestor_classes & IGNORED_CLASSES)
        if self.current is not None and not self.hidden_depth:
            class_set = set(classes)
            kind = ""
            if "speaker-notes" in class_set:
                kind = "note"
            elif "source-note" in class_set:
                kind = "source"
            elif not inside_ignored and (tag in CAPTURE_TAGS or class_set & CAPTURE_CLASSES):
                kind = "block"
            if kind:
                self.captures.append(Capture(tag=tag, classes=classes, kind=kind))

        if tag not in VOID_TAGS:
            self.open_elements.append((tag, classes))

    def handle_startendtag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        self.handle_starttag(tag, attrs)
        self.handle_endtag(tag)

    def handle_data(self, data: str) -> None:
        if self.current is None or self.hidden_depth:
            return
        for capture in self.captures:
            capture.parts.append(data)

    def handle_endtag(self, tag: str) -> None:
        if self.current is not None and not self.hidden_depth:
            for index in range(len(self.captures) - 1, -1, -1):
                capture = self.captures[index]
                if capture.tag != tag:
                    continue
                text = clean("".join(capture.parts))
                if text:
                    if capture.kind == "note":
                        self.current.notes.append(text)
                    elif capture.kind == "source":
                        self.current.sources.append(text)
                    else:
                        self.current.blocks.append(Block(capture.tag, capture.classes, text))
                self.captures.pop(index)
                break

        if tag in {"script", "style", "template"} and self.hidden_depth:
            self.hidden_depth -= 1

        if tag == "section" and self.current is not None:
            self.section_depth -= 1
            if self.section_depth == 0:
                self.current = None
                self.captures.clear()

        for index in range(len(self.open_elements) - 1, -1, -1):
            if self.open_elements[index][0] == tag:
                del self.open_elements[index:]
                break


def clean(text: str) -> str:
    return SPACE_RE.sub(" ", text).strip()


def normalize(text: str) -> str:
    return PUNCT_RE.sub("", text).lower()


def display_length(text: str) -> int:
    return len(clean(text))


def tokens(text: str) -> set[str]:
    compact = normalize(text)
    latin = set(LATIN_WORD_RE.findall(text.lower()))
    cjk = "".join(CJK_RE.findall(compact))
    grams = {cjk[index : index + 2] for index in range(max(0, len(cjk) - 1))}
    return latin | grams


def finding(severity: str, code: str, message: str, slides: Iterable[int] = ()) -> dict[str, object]:
    return {
        "severity": severity,
        "code": code,
        "slides": list(slides),
        "message": message,
    }


def audit(slides: list[Slide]) -> list[dict[str, object]]:
    findings: list[dict[str, object]] = []
    if not slides:
        return [finding("error", "no-slides", "未找到 class=\"slide\" 的 section。")]

    title_map: dict[str, list[int]] = defaultdict(list)
    summary_map: dict[str, list[int]] = defaultdict(list)
    block_map: dict[str, list[tuple[int, str]]] = defaultdict(list)

    for slide in slides:
        if not slide.title:
            findings.append(finding("error", "missing-title", "缺少 data-title。", [slide.index]))
        else:
            title_map[normalize(slide.title)].append(slide.index)
            if display_length(slide.title) > 14:
                findings.append(finding("warning", "long-title", f"data-title 偏长（{display_length(slide.title)} 字）：{slide.title}", [slide.index]))

        if not slide.summary:
            findings.append(finding("error", "missing-summary", "缺少 data-summary。", [slide.index]))
        else:
            summary_map[normalize(slide.summary)].append(slide.index)
            length = display_length(slide.summary)
            if length < 12 or length > 64:
                findings.append(finding("warning", "summary-length", f"data-summary 长度为 {length}，建议保持在 12–64 字。", [slide.index]))

        if not slide.headings:
            findings.append(finding("error", "missing-heading", "缺少 h1–h4 主标题。", [slide.index]))
        elif display_length(slide.headings[0]) > 34:
            findings.append(finding("warning", "long-heading", f"主标题偏长（{display_length(slide.headings[0])} 字）：{slide.headings[0]}", [slide.index]))

        visible_chars = display_length(slide.visible_text)
        if visible_chars > 760:
            findings.append(finding("warning", "dense-slide", f"可见文案约 {visible_chars} 字，存在版式过载风险。", [slide.index]))

        if NUMBER_CLAIM_RE.search(slide.visible_text) and not slide.sources:
            findings.append(finding("warning", "numeric-without-source", "包含数字或比例，但未发现 source-note；请确认来源与适用范围。", [slide.index]))

        for text in slide.visible_blocks:
            normalized = normalize(text)
            if len(normalized) >= 14:
                block_map[normalized].append((slide.index, text))

    for normalized, indexes in title_map.items():
        if normalized and len(indexes) > 1:
            findings.append(finding("error", "duplicate-title", "多个页面使用相同 data-title。", indexes))
    for normalized, indexes in summary_map.items():
        if normalized and len(indexes) > 1:
            findings.append(finding("error", "duplicate-summary", "多个页面使用相同 data-summary。", indexes))

    for occurrences in block_map.values():
        slide_indexes = sorted({index for index, _ in occurrences})
        if len(slide_indexes) > 1:
            sample = occurrences[0][1]
            findings.append(finding("warning", "duplicate-block", f"跨页重复文案：{sample[:90]}", slide_indexes))

    block_records: list[tuple[int, str, str]] = []
    for slide in slides:
        for text in slide.visible_blocks:
            normalized = normalize(text)
            if len(normalized) >= 24:
                block_records.append((slide.index, text, normalized))

    reported_pairs: set[tuple[int, int, str, str]] = set()
    for left_index, (slide_a, text_a, norm_a) in enumerate(block_records):
        for slide_b, text_b, norm_b in block_records[left_index + 1 :]:
            if slide_a == slide_b or norm_a == norm_b:
                continue
            length_ratio = min(len(norm_a), len(norm_b)) / max(len(norm_a), len(norm_b))
            if length_ratio < 0.72:
                continue
            ratio = SequenceMatcher(None, norm_a, norm_b, autojunk=False).ratio()
            if ratio < 0.88:
                continue
            key = (min(slide_a, slide_b), max(slide_a, slide_b), norm_a[:24], norm_b[:24])
            if key in reported_pairs:
                continue
            reported_pairs.add(key)
            findings.append(
                finding(
                    "warning",
                    "near-duplicate-block",
                    f"疑似同义复述（相似度 {ratio:.0%}）：“{text_a[:56]}” / “{text_b[:56]}”",
                    [slide_a, slide_b],
                )
            )

    for left_index, slide_a in enumerate(slides):
        tokens_a = tokens(slide_a.visible_text)
        if len(tokens_a) < 12:
            continue
        for slide_b in slides[left_index + 1 :]:
            tokens_b = tokens(slide_b.visible_text)
            if len(tokens_b) < 12:
                continue
            similarity = len(tokens_a & tokens_b) / len(tokens_a | tokens_b)
            if similarity >= 0.58:
                findings.append(
                    finding(
                        "warning",
                        "slide-overlap",
                        f"整页词汇重叠较高（Jaccard {similarity:.0%}），请人工确认页面职责是否重复。",
                        [slide_a.index, slide_b.index],
                    )
                )

    order = {"error": 0, "warning": 1, "info": 2}
    return sorted(findings, key=lambda item: (order[str(item["severity"])], item["slides"], item["code"]))


def slide_payload(slide: Slide) -> dict[str, object]:
    return {
        "index": slide.index,
        "title": slide.title,
        "summary": slide.summary,
        "headings": slide.headings,
        "visible_characters": display_length(slide.visible_text),
        "source_notes": slide.sources,
        "speaker_notes": len(slide.notes),
    }


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("html", type=Path, help="HTML presentation to audit")
    parser.add_argument("--format", choices=("text", "json"), default="text", dest="output_format")
    parser.add_argument("--show-slides", action="store_true", help="include the slide inventory in text output")
    parser.add_argument("--fail-on", choices=("none", "error", "warning"), default="error")
    return parser.parse_args()


def main() -> int:
    args = parse_args()
    if not args.html.is_file():
        print(f"error: file not found: {args.html}", file=sys.stderr)
        return 2

    parser = DeckParser()
    try:
        parser.feed(args.html.read_text(encoding="utf-8"))
    except (OSError, UnicodeError) as exc:
        print(f"error: cannot read {args.html}: {exc}", file=sys.stderr)
        return 2

    findings = audit(parser.slides)
    counts = {severity: sum(item["severity"] == severity for item in findings) for severity in ("error", "warning", "info")}
    payload = {
        "file": str(args.html),
        "slide_count": len(parser.slides),
        "counts": counts,
        "slides": [slide_payload(slide) for slide in parser.slides],
        "findings": findings,
    }

    if args.output_format == "json":
        print(json.dumps(payload, ensure_ascii=False, indent=2))
    else:
        print(f"Deck: {args.html} | slides={len(parser.slides)} | errors={counts['error']} warnings={counts['warning']}")
        if args.show_slides:
            for slide in parser.slides:
                heading = slide.headings[0] if slide.headings else "(无标题)"
                print(f"  {slide.index:02d}. {slide.title or '(无 data-title)'} — {heading} [{display_length(slide.visible_text)} 字]")
        if findings:
            print("Findings:")
            for item in findings:
                locations = ",".join(str(value) for value in item["slides"]) or "-"
                print(f"  [{str(item['severity']).upper()}] {item['code']} slides={locations}: {item['message']}")
        else:
            print("Findings: none")

    if args.fail_on == "warning" and (counts["error"] or counts["warning"]):
        return 1
    if args.fail_on == "error" and counts["error"]:
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
