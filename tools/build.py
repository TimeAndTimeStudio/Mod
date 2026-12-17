#!/usr/bin/env python3
"""สร้างเว็บทั้งชุดจาก site.json + blog.json + template/page.html

    python3 tools/build.py          # สร้างทุกหน้า + sitemap/robots/manifest/404
    python3 tools/build.py --check  # ตรวจอย่างเดียว ไม่เขียนไฟล์

ทุกอย่างที่แสดงบนเว็บมาจาก site.json (หน้า) และ blog.json (บทความ)
ไฟล์ที่สร้างแล้วห้ามแก้ด้วยมือ เพราะรอบถัดไปจะถูกเขียนทับ

โครงที่สร้าง:
    index.html
    join/index.html  rules/index.html  about/index.html  donate/index.html
    blog/index.html  blog/<slug>/index.html
    sitemap.xml  robots.txt  manifest.webmanifest  404.html
"""

from __future__ import annotations

import html
import json
import os
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CONFIG = ROOT / "site.json"
BLOG = ROOT / "blog.json"
TEMPLATE = ROOT / "template" / "page.html"

# แท็กที่อนุญาตใน config — นอกนี้ถูก escape เป็นข้อความธรรมดา
ALLOWED = {"code", "strong", "em", "b", "i"}
SLUG_RE = re.compile(r"^/(?:[a-z0-9-]+/)*$")


# ---------------------------------------------------------------- escaping


def inline(text) -> str:
    """escape ทั้งหมดก่อน แล้วค่อยเปิดแท็กที่อนุญาตกลับ

    ลำดับสำคัญ: ถ้าเปิดแท็กก่อน escape ผู้ใช้ config จะแทรก <script> ได้
    """
    if text is None:
        return ""
    safe = html.escape(str(text), quote=False)
    for tag in ALLOWED:
        safe = safe.replace(f"&lt;{tag}&gt;", f"<{tag}>")
        safe = safe.replace(f"&lt;/{tag}&gt;", f"</{tag}>")
    return safe


def attr(text) -> str:
    """ค่าที่จะไปอยู่ใน attribute — escape เครื่องหมายคำพูดด้วย"""
    return html.escape(str(text or ""), quote=True)


def plain(text) -> str:
    """ตัดแท็กออก เหลือข้อความล้วน (ใช้กับ JSON-LD และ meta ที่ไม่ควรมีแท็ก)"""
    return html.unescape(re.sub(r"<[^>]+>", "", str(text or "")))


# ---------------------------------------------------------------- helpers


def depth_of(slug: str) -> int:
    """จำนวนระดับโฟลเดอร์ของหน้านั้น — ใช้คำนวณ path สัมพัทธ์"""
    return len([p for p in slug.split("/") if p])


def rel(slug: str, prefix: str = "") -> str:
    """แปลง path สัมพัทธ์จากรากให้เป็น path จากหน้านั้น

    rel("/join/", "style.css") -> "../style.css"
    rel("/", "style.css")      -> "style.css"
    rel("/blog/x/", "style.css") -> "../../style.css"
    """
    return "../" * depth_of(slug) + prefix


def sub_table(pairs, head) -> str:
    out = ['\t\t<table>']
    out.append("\t\t\t<tr>" + "".join(f"<th>{inline(h)}</th>" for h in head) + "</tr>")
    for left, right in pairs:
        out.append(f"\t\t\t<tr><td>{inline(left)}</td><td>{inline(right)}</td></tr>")
    out.append("\t\t</table>")
    return "\n".join(out)


# ---------------------------------------------------------------- monitor


def load_monitor() -> dict:
    path = ROOT / "monitor.json"
    if not path.exists():
        return {}
    return json.loads(path.read_text(encoding="utf-8"))


def monitor_address() -> str:
    m = load_monitor()
    host = (m.get("address") or "").strip()
    if not host:
        return "ยังไม่ประกาศ"
    return f'{host}:{m.get("port", 25565)}'


def pending_panel() -> str:
    """กล่องสถานะที่ยังไม่มีข้อมูล — script ในหน้าเว็บจะยิง API เองตอนเปิดหน้า

    ไม่มีการรันสคริปต์บนเครื่องอีกต่อไป ทุกอย่างเกิดในเบราว์เซอร์
    """
    m = load_monitor()
    host = (m.get("address") or "").strip()
    port = m.get("port", 25565)
    return (
        f'\t\t<div class="status-panel pending" data-address="{attr(host)}" data-port="{port}">\n'
        f'\t\t\t<p class="status-head">\n'
        f'\t\t\t\t<span class="dot" aria-hidden="true"></span>\n'
        f'\t\t\t\t<strong>กำลังเช็ค...</strong>\n'
        f'\t\t\t\t<span class="status-note"></span>\n'
        f'\t\t\t</p>\n'
        f'\t\t\t<p class="status-players">รอสักครู่</p>\n'
        f'\t\t</div>'
    )


# script เช็คสถานะ — ฝังเฉพาะหน้าที่มีกล่องสถานะ (data-address)
# หน้าบทความจึงไม่มี script นอกบล็อก JSON-LD อ่านจาก blog.json ล้วน
STATUS_SCRIPT = r"""
(function(){
  var panels=document.querySelectorAll('.status-panel[data-address]');
  if(!panels.length)return;
  var api='https://api.mcsrvstat.us/3/';
  panels.forEach(function(p){
    var host=p.getAttribute('data-address');
    var port=p.getAttribute('data-port');
    if(!host)return;
    fetch(api+host+':'+port)
      .then(function(r){return r.json()})
      .then(function(d){
        var online=!!d.online;
        var cls=online?'online':'offline';
        var title=online?'ออนไลน์':'ออฟไลน์';
        var players=d.players||{};
        var po=players.online,pm=players.max;
        var sample=(players.list||[]).map(function(e){return e.name}).filter(Boolean);
        var total=po!=null?(pm!=null?po+'/'+pm:String(po)):null;
        var body;
        if(online){
          if(!po)body='ยังไม่มีคนเล่น'+(total?' · '+total:'');
          else if(sample.length)body=(total||'')+' · '+sample.join(', ');
          else body='มีผู้เล่น '+(total||'');
        }else{
          body='ไม่ตอบสนอง';
        }
        var now=new Date();
        var ts=now.toISOString().replace('T',' ').replace(/\.\d+Z$/,' UTC');
        var note=online?'เช็คล่าสุด '+ts:'ลองล่าสุด '+ts;
        p.className='status-panel '+cls;
        p.innerHTML=
          '<p class="status-head"><span class="dot" aria-hidden="true"></span>'+
          '<strong>'+title+'</strong>'+
          '<span class="status-note">— '+note+'</span></p>'+
          '<p class="status-players">'+body+'</p>';
      })
      .catch(function(){
        p.className='status-panel offline';
        p.innerHTML=
          '<p class="status-head"><span class="dot" aria-hidden="true"></span>'+
          '<strong>ออฟไลน์</strong>'+
          '<span class="status-note">— ต่อ API ไม่ได้</span></p>'+
          '<p class="status-why">ไม่สามารถเช็คสถานะได้ในตอนนี้</p>';
      });
  });
})();

"""


# ---------------------------------------------------------------- blocks


def block_join(b: dict, slug: str, cfg: dict) -> str:
    """กล่องข้อมูลเซิร์ฟเวอร์ + กล่องสถานะผู้เล่น

    ที่อยู่โชว์เฉพาะหน้าที่ตั้ง `"address": true` — ต้องการให้เห็นแค่หน้าเข้าเกม
    ที่อยู่มาจาก monitor.json เท่านั้น ห้ามพิมพ์ใน site.json
    กล่องสถานะเป็น HTML นิ่ง — script ในหน้าเว็บยิง API เองตอนเปิดหน้า
    """
    meta = "\n".join(
        f'\t\t\t\t<div>{inline(m["label"])} <strong>{inline(m["value"])}</strong></div>'
        for m in b["meta"]
    )

    links = ""
    if b.get("links"):
        items = "\n".join(
            f'\t\t\t<a href="{attr(l["href"])}">{inline(l["label"])}</a>'
            for l in b["links"]
        )
        links = f'\n\t\t<p class="more-links">\n{items}\n\t\t</p>'

    address = ""
    if b.get("address"):
        label = b.get("address_label") or "ที่อยู่เซิร์ฟเวอร์"
        address = f'''			<div class="join-ip">
				<span class="label">{inline(label)}</span>
				<span class="address">{inline(monitor_address())}</span>
			</div>
'''

    return f'''	<section id="join">
		<div class="join">
{address}			<div class="join-meta">
{meta}
			</div>
		</div>

{pending_panel()}

		<div class="notice">
			<p>
				<strong>{inline(b["notice"]["strong"])}</strong>
				{inline(b["notice"]["text"])}
			</p>
		</div>{links}
	</section>'''


def block_links(b: dict, slug: str = "/", cfg: dict | None = None) -> str:
    items = "\n".join(
        f'\t\t\t<li>\n'
        f'\t\t\t\t<a href="{attr(i["href"])}">{inline(i["label"])}</a>\n'
        f'\t\t\t\t<span>{inline(i.get("note", ""))}</span>\n'
        f"\t\t\t</li>"
        for i in b["items"]
    )
    return f'''	<section>
		<h2>{inline(b["title"])}</h2>
		<ul class="page-links">
{items}
		</ul>
	</section>'''


def block_section(b: dict, slug: str, cfg: dict) -> str:
    inner = "\n\n".join(render_block(x, slug, cfg) for x in b["blocks"])
    lede = (
        f'\n\t\t<p class="lede">\n\t\t\t{inline(b["lede"])}\n\t\t</p>'
        if b.get("lede")
        else ""
    )
    return f'''	<section>
		<h2>{inline(b["title"])}</h2>{lede}

{inner}
	</section>'''


def block_steps(b: dict, slug: str = "/", cfg: dict | None = None) -> str:
    steps = []
    for step in b["items"]:
        block = f'\t\t\t<li>\n\t\t\t\t<strong>{inline(step["title"])}</strong>\n'
        if step.get("code"):
            block += f"\t\t\t\t<pre><code>{inline(step['code'])}</code></pre>\n"
        block += f"\t\t\t\t{inline(step['text'])}\n\t\t\t</li>"
        steps.append(block)
    return f'\t\t<ol class="steps">\n{chr(10).join(steps)}\n\t\t</ol>'


def block_table(b: dict, slug: str = "/", cfg: dict | None = None) -> str:
    table = sub_table(b["rows"], b["head"])
    if b.get("gap"):
        table = table.replace('<table>', '<table class="table-gap">', 1)
    return table


def block_notice(b: dict, slug: str = "/", cfg: dict | None = None) -> str:
    return f'''		<div class="notice">
			<p>
				{inline(b["text"])}
			</p>
		</div>'''


def block_prose(b: dict, slug: str = "/", cfg: dict | None = None) -> str:
    return f'\t\t<p class="prose">\n\t\t\t{inline(b["text"])}\n\t\t</p>'


def block_pill(b: dict, slug: str = "/", cfg: dict | None = None) -> str:
    return f'''		<div class="status-line">
			<span class="pill">{inline(b["label"])}</span>
			<span>{inline(b["note"])}</span>
		</div>'''


def block_promises(b: dict, slug: str = "/", cfg: dict | None = None) -> str:
    promises = "\n".join(
        f"\t\t\t\t<li><strong>{inline(k)}</strong> — {inline(v)}</li>"
        for k, v in b["items"]
    )
    return f'''		<div class="donate-box">
			<h3>{inline(b["title"])}</h3>
			<ul>
{promises}
			</ul>
		</div>'''


def block_credit(b: dict, slug: str = "/", cfg: dict | None = None) -> str:
    return f'\t\t<p class="credit">\n\t\t\t{inline(b["text"])}\n\t\t</p>'


def block_repo_credit(b: dict, slug: str = "/", cfg: dict | None = None) -> str:
    """เครดิตที่มีลิงก์ repo — ประกอบเอง ไม่รับ HTML จาก config"""
    org = cfg["org"]
    repo_html = (
        f'<a href="{attr(org["repo"])}" rel="noopener">'
        f'{inline(org["repo"].replace("https://", ""))}</a>'
    )
    text = b["text"].replace("{repo}", "\0")
    before, _, after = text.partition("\0")
    return (
        f'\t\t<p class="credit">\n\t\t\t{inline(before)}{repo_html}{inline(after)}\n\t\t</p>'
    )


def block_posts(b: dict, slug: str = "/", cfg: dict | None = None) -> str:
    posts = load_blog()["posts"][: int(b.get("limit") or 3)]
    if not posts:
        return ""
    items = "\n".join(
        f'\t\t\t<li>\n'
        f'\t\t\t\t<a href="/blog/{attr(p["slug"])}/">{inline(p["title"])}</a>\n'
        f'\t\t\t\t<span>{inline(p["date"])} · {inline(p.get("tag", ""))}</span>\n'
        f"\t\t\t</li>"
        for p in posts
    )
    return f'''	<section>
		<h2>บทความล่าสุด</h2>
		<ul class="page-links">
{items}
		</ul>
	</section>'''


# ----------------------------------------------------------- blog blocks


def blog_block_prose(b: dict) -> str:
    return f'\t<p class="prose">\n\t\t{inline(b["text"])}\n\t</p>'


def blog_block_heading(b: dict) -> str:
    return f"\t<h2>{inline(b['text'])}</h2>"


def blog_block_list(b: dict) -> str:
    items = "\n".join(f"\t\t<li>{inline(i)}</li>" for i in b["items"])
    return f'\t<ul class="post-list">\n{items}\n\t</ul>'


def blog_block_code(b: dict) -> str:
    return f"\t<pre><code>{inline(b['text'])}</code></pre>"


def blog_block_quote(b: dict) -> str:
    return f"\t<blockquote>\n\t\t<p>{inline(b['text'])}</p>\n\t</blockquote>"


def blog_block_table(b: dict) -> str:
    return sub_table(b["rows"], b["head"])


BLOG_BLOCKS = {
    "prose": blog_block_prose,
    "heading": blog_block_heading,
    "list": blog_block_list,
    "code": blog_block_code,
    "quote": blog_block_quote,
    "table": blog_block_table,
}


def render_blog_block(b: dict) -> str:
    fn = BLOG_BLOCKS.get(b.get("type"))
    if fn is None:
        raise SystemExit(f"blog block ชนิดไม่รู้จัก: {b.get('type')!r}")
    return fn(b)


# ---------------------------------------------------------------- pages


PAGE_BLOCKS = {
    "join": None,  # ต้องรับ cfg
    "links": block_links,
    "section": block_section,
    "steps": block_steps,
    "table": block_table,
    "notice": block_notice,
    "prose": block_prose,
    "pill": block_pill,
    "promises": block_promises,
    "credit": block_credit,
    "repo_credit": block_repo_credit,
    "posts": block_posts,
}


def render_block(b: dict, slug: str, cfg: dict) -> str:
    kind = b.get("type")
    if kind == "join":
        return block_join(b, slug, cfg)
    if kind == "credit":
        return block_credit(b, slug, cfg)
    fn = PAGE_BLOCKS.get(kind)
    if fn is not None:
        return fn(b, slug, cfg)
    # ชนิดที่ใช้เฉพาะในบทความ
    return render_blog_block(b)


# ---------------------------------------------------------------- nav


def active_nav(cfg: dict, slug: str) -> str:
    current = slug
    out = []
    for n in cfg["nav"]:
        href = n["href"]
        is_active = href == current or (href != "/" and current.startswith(href))
        if is_active:
            out.append(
                f'\t\t\t<a href="{attr(href)}" aria-current="page">'
                f'{inline(n["label"])}</a>'
            )
        else:
            out.append(f'\t\t\t<a href="{attr(href)}">{inline(n["label"])}</a>')
    return "\n".join(out)


# ---------------------------------------------------------------- json-ld


def jsonld_common(cfg: dict) -> dict:
    site = cfg["site"]
    org = cfg["org"]
    base = site["url"].rstrip("/") + "/"
    icons = site["icons"]

    return {
        "website": {
            "@type": "WebSite",
            "@id": f"{base}#website",
            "url": site["url"],
            "name": site["name"],
            "description": site["description"],
            "inLanguage": f"{site['lang']}-TH",
            "publisher": {"@id": f"{base}#org"},
        },
        "org": {
            "@type": "Organization",
            "@id": f"{base}#org",
            "name": org["name"],
            "url": org["url"],
            "logo": {
                "@type": "ImageObject",
                "url": f"{base}{icons['large']}",
                "width": 512,
                "height": 512,
            },
        },
        "base": base,
    }


def build_jsonld(cfg: dict, page: dict) -> str:
    site = cfg["site"]
    common = jsonld_common(cfg)
    base = common["base"]
    kind = page.get("jsonld") or "page"
    graph = [common["website"], common["org"]]

    if kind == "home":
        graph.append(
            {
                "@type": "VideoGame",
                "@id": f"{base}#server",
                "name": site["name"],
                "description": site["description"],
                "url": site["url"],
                "image": f"{base}{site['icons']['og']}",
                "gamePlatform": "PC",
                "genre": "Massively Multiplayer",
                "playMode": "MultiPlayer",
                "operatingSystem": "Windows, macOS, Linux",
                "applicationCategory": "Game Server",
                "publisher": {"@id": f"{base}#org"},
            }
        )
        if cfg.get("faq"):
            graph.append(
                {
                    "@type": "FAQPage",
                    "@id": f"{base}#faq",
                    "mainEntity": [
                        {
                            "@type": "Question",
                            "name": plain(item["q"]),
                            "acceptedAnswer": {
                                "@type": "Answer",
                                "text": plain(item["a"]),
                            },
                        }
                        for item in cfg["faq"]
                    ],
                }
            )
    elif kind == "blog-index":
        graph.append(
            {
                "@type": "Blog",
                "@id": f"{base}blog/#blog",
                "url": f"{base}blog/",
                "name": page["title"],
                "description": page["description"],
                "inLanguage": f"{site['lang']}-TH",
                "publisher": {"@id": f"{base}#org"},
            }
        )
    elif kind == "post":
        graph.append(
            {
                "@type": "BlogPosting",
                "@id": f"{page['url']}#post",
                "url": page["url"],
                "headline": page["h1"],
                "description": page["description"],
                "datePublished": page["date"],
                "dateModified": page["date"],
                "inLanguage": f"{site['lang']}-TH",
                "author": {"@id": f"{base}#org"},
                "publisher": {"@id": f"{base}#org"},
                "mainEntityOfPage": page["url"],
            }
        )
    else:
        graph.append(
            {
                "@type": "WebPage",
                "@id": f"{page['url']}#page",
                "url": page["url"],
                "name": page["h1"],
                "description": page["description"],
                "inLanguage": f"{site['lang']}-TH",
                "isPartOf": {"@id": f"{base}#website"},
            }
        )

    doc = {"@context": "https://schema.org", "@graph": graph}
    return json.dumps(doc, ensure_ascii=False, indent=2)


# ---------------------------------------------------------------- render


def render(cfg: dict, page: dict) -> str:
    site = cfg["site"]
    icons = site["icons"]
    brand = cfg["brand"]
    footer = cfg["footer"]
    slug = page["slug"]

    body = "\n\n".join(render_block(b, slug, cfg) for b in page.get("blocks", []))

    meta = ""
    if page.get("meta"):
        spans = "".join(
            f"<span>{inline(m)}</span>" for m in page["meta"] if m
        )
        meta = f'\n\t<div class="page-meta">{spans}</div>'

    values = {
        "LANG": attr(site["lang"]),
        "TITLE": attr(page["title"]),
        "DESCRIPTION": attr(page["description"]),
        "KEYWORDS": attr(site["keywords"]),
        "AUTHOR": attr(site["author"]),
        "ROBOTS": page.get("robots") or "index, follow, max-image-preview:large",
        "THEME_COLOR": attr(site["theme_color"]),
        "URL": attr(page["url"]),
        "LOCALE": attr(site["locale"]),
        "SITE_NAME": attr(site["name"]),
        "OG_TYPE": "article" if page.get("kind") == "post" else "website",
        "OG_TITLE": attr(page["title"]),
        "OG_DESCRIPTION": attr(page.get("og_description") or page["description"]),
        "OG_ALT": attr(page.get("og_alt") or site["og_alt"]),
        "OG_IMAGE": attr(
            page["url"].rsplit("/", 1)[0] + "/" + icons["og"]
            if page.get("kind") == "post"
            else site["url"] + icons["og"]
        ),
        "TWITTER_DESCRIPTION": attr(page["description"]),
        "ICON_FAVICON": rel(slug, icons["favicon"]),
        "ICON_PNG32": rel(slug, icons["png32"]),
        "ICON_APPLE": rel(slug, icons["apple"]),
        "MANIFEST": rel(slug, "manifest.webmanifest"),
        "STYLESHEET": rel(slug, "style.css"),
        "HEAD_EXTRA": build_head_extra(cfg, page),
        "JSONLD": build_jsonld(cfg, page),
        "HOME_HREF": rel(slug) or "./",
        "BRAND_NAME": inline(brand["name"]),
        "BRAND_TAG": inline(brand["tag"]),
        "NAV": active_nav(cfg, slug),
        "H1": inline(page["h1"]),
        "LEDE": inline(page.get("lede", "")),
        "META": meta,
        "BLOCKS": body,
        "FOOTER_LINE1": inline(footer["line1"]),
        "FOOTER_META": footer_meta(cfg, page),
        "STATUS_SCRIPT": (
            "\n<script>\n" + STATUS_SCRIPT + "\n</script>"
            if "data-address" in body
            else ""
        ),
        "BODY_CLASS": "post" if page.get("kind") == "post" else "page",
        "ARTICLE_CLASS": "post" if page.get("kind") == "post" else "page",
    }

    template = TEMPLATE.read_text(encoding="utf-8")
    for key, value in values.items():
        template = template.replace("{{%s}}" % key, value)

    leftover = re.findall(r"\{\{[A-Z_]+\}\}", template)
    if leftover:
        raise SystemExit(f"template ยังมี placeholder ที่ไม่มีค่า: {set(leftover)}")
    return apply_base(template, cfg)


def base_path(cfg: dict) -> str:
    """ส่วน path ของ site.url — GitHub Pages แบบโปรเจกต์อยู่ใต้ /Mod

    ลิงก์ภายในทั้งหมดเขียนเป็น /join/ แล้วเติม base ทีหลัง
    เพราะถ้าเขียนเป็น /join/ ตรง ๆ จะไปชนรากโดเมน ไม่ใช่รากเว็บ
    """
    from urllib.parse import urlsplit

    return urlsplit(cfg["site"]["url"]).path.rstrip("/")


def apply_base(text: str, cfg: dict) -> str:
    base = base_path(cfg)
    if not base:
        return text
    return text.replace('href="/', f'href="{base}/').replace('src="/', f'src="{base}/')


def build_head_extra(cfg: dict, page: dict) -> str:
    """hreflang ของบทความชี้ไปหน้านั้นเอง ส่วนหน้าอื่นชี้ไปหน้าแรก"""
    return ""


def footer_meta(cfg: dict, page: dict) -> str:
    org = cfg["org"]
    label = inline(cfg["footer"]["source_label"])
    repo = attr(org["repo"])
    license_ = attr(org["license"])
    note = inline(cfg["footer"]["disclaimer"])
    parts = [
        f'<a href="{repo}" rel="noopener">{label}</a> ({license_})',
    ]
    if cfg["footer"].get("blog"):
        parts.append(
            f'<a href="{attr("/" + cfg["blog"]["slug"] + "/")}">'
            f'{inline(cfg["footer"]["blog"])}</a>'
        )
    parts.append(note)
    return "·\n\t\t\t".join(parts)


# ---------------------------------------------------------------- blog


def load_blog() -> dict:
    if not BLOG.exists():
        return {"posts": []}
    return json.loads(BLOG.read_text(encoding="utf-8"))


def post_pages(cfg: dict) -> list[dict]:
    blog = cfg["blog"]
    posts = load_blog()["posts"]
    pages: list[dict] = []

    seen = set()
    for p in posts:
        slug = p["slug"]
        if not re.fullmatch(r"[a-z0-9-]+", slug):
            raise SystemExit(
                f"blog slug ผิดรูปแบบ: {slug!r} (ต้องเป็น a-z 0-9 และขีดกลาง)"
            )
        if slug in seen:
            raise SystemExit(f"blog slug ซ้ำ: {slug}")
        seen.add(slug)

    ordered = sorted(posts, key=lambda p: p["date"], reverse=True)

    pages.append(
        {
            "slug": f"/{blog['slug']}/",
            "title": blog["title"],
            "description": blog["description"],
            "h1": blog["heading"],
            "lede": blog["lede"],
            "jsonld": "blog-index",
            "url": cfg["site"]["url"] + blog["slug"] + "/",
            "kind": "blog-index",
            "blocks": [{"type": "posts", "limit": len(ordered) or 1}],
        }
    )

    for p in ordered:
        blocks = list(p.get("blocks") or [])
        if not blocks:
            blocks = [{"type": "prose", "text": p.get("lede", "")}]
        pages.append(
            {
                "slug": f"/{blog['slug']}/{p['slug']}/",
                "title": f'{p["title"]} — {cfg["site"]["name"]}',
                "description": plain(p.get("lede") or p["title"]),
                "og_description": plain(p.get("lede") or p["title"]),
                "h1": p["title"],
                "lede": p.get("lede", ""),
                "meta": [p["date"], p.get("tag", "")],
                "jsonld": "post",
                "kind": "post",
                "date": p["date"],
                "url": cfg["site"]["url"] + f'{blog["slug"]}/{p["slug"]}/',
                "blocks": blocks,
            }
        )
    return pages


# ---------------------------------------------------------------- output


def write(path: Path, text: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    temp = path.with_suffix(path.suffix + ".tmp")
    temp.write_text(text, encoding="utf-8")
    os.replace(temp, path)


def build_robots(cfg: dict) -> str:
    base = cfg["site"]["url"]
    return (
        "# Time SMP Open World\n"
        "User-agent: *\n"
        "Allow: /\n\n"
        f"Sitemap: {base}sitemap.xml\n"
    )


def build_sitemap(cfg: dict, pages: list[dict], lastmod: str) -> str:
    site = cfg["site"]
    rows = []
    for p in pages:
        priority = "1.0" if p["slug"] == "/" else "0.8"
        if p.get("kind") == "post":
            priority = "0.6"
        image = (
            f'''\n\t\t<image:image>
\t\t\t<image:loc>{html.escape(site["url"] + site["icons"]["og"])}</image:loc>
\t\t\t<image:title>{html.escape(site["name"])}</image:title>
\t\t</image:image>'''
            if p["slug"] == "/"
            else ""
        )
        rows.append(
            f'''\t<url>
\t\t<loc>{html.escape(p["url"])}</loc>
\t\t<lastmod>{lastmod}</lastmod>
\t\t<changefreq>{"daily" if p.get("kind") == "post" else "weekly"}</changefreq>
\t\t<priority>{priority}</priority>{image}
\t</url>'''
        )
    body = "\n".join(rows)
    return f'''<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9"
        xmlns:image="http://www.google.com/schemas/sitemap-image/1.1">
{body}
</urlset>
'''


def build_manifest(cfg: dict) -> str:
    site = cfg["site"]
    icons = site["icons"]
    data = {
        "name": site["name"],
        "short_name": "Time SMP",
        "description": site["description"],
        "lang": site["lang"],
        "dir": "ltr",
        "start_url": "./",
        "scope": "./",
        "display": "standalone",
        "background_color": "#f7f4f0",
        "theme_color": site["theme_color"],
        "icons": [
            {"src": icons["large"], "sizes": "512x512", "type": "image/png", "purpose": "any"},
            {"src": icons["apple"], "sizes": "180x180", "type": "image/png"},
            {"src": icons["png32"], "sizes": "32x32", "type": "image/png"},
        ],
    }
    return json.dumps(data, ensure_ascii=False, indent=2) + "\n"


def build_404(cfg: dict) -> str:
    site = cfg["site"]
    return f'''<!DOCTYPE html>
<html lang="{attr(site["lang"])}">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>ไม่พบหน้านี้ — {attr(site["name"])}</title>
<meta name="description" content="ไม่พบหน้าที่คุณต้องการ กลับไปที่หน้าแรกของ {attr(site["name"])}">
<meta name="robots" content="noindex, follow">
<meta name="theme-color" content="{attr(site["theme_color"])}">
<meta name="generator" content="tools/build.py">
<link rel="icon" href="/favicon.ico" sizes="32x32">
<link rel="icon" type="image/png" href="/favicon-32.png" sizes="32x32">
<link rel="apple-touch-icon" href="/apple-touch-icon.png">
<link rel="stylesheet" href="/style.css">
</head>
<body>

<header class="site-head">
	<div class="shell">
		<p class="logo"><a href="/">{inline(cfg["brand"]["name"])} <span class="tag">{inline(cfg["brand"]["tag"])}</span></a></p>
	</div>
</header>

<main>
<div class="shell">
	<div class="error-page">
		<h1>ไม่พบหน้านี้</h1>
		<p>
			หน้านี้ไม่มีอยู่ หรือถูกย้ายไปแล้ว
		</p>
		<p class="more-links">
			<a href="/">หน้าแรก</a>
			<a href="/">เข้าเกม</a>
			<a href="/blog/">บทความ</a>
		</p>
	</div>
</div>
</main>

<footer class="site-foot">
	<div class="shell">
		<p>{inline(cfg["footer"]["line1"])}</p>
	</div>
</footer>

</body>
</html>
'''


def output_path(slug: str) -> Path:
    if slug == "/":
        return ROOT / "index.html"
    return ROOT / slug.strip("/") / "index.html"


def main() -> int:
    cfg = json.loads(CONFIG.read_text(encoding="utf-8"))

    # เติมค่าที่คำนวณได้ให้ทุกหน้า
    base = cfg["site"]["url"]
    pages: list[dict] = []
    for p in cfg["pages"]:
        p = dict(p)
        slug = p["slug"]
        if not SLUG_RE.match(slug):
            raise SystemExit(f"page slug ผิดรูปแบบ: {slug!r} ต้องขึ้นต้นและปิดท้ายด้วย /")
        p["url"] = base if slug == "/" else base.rstrip("/") + slug
        pages.append(p)

    pages.extend(post_pages(cfg))

    rendered: dict[Path, str] = {}
    for p in pages:
        text = render(cfg, p)
        rendered[output_path(p["slug"])] = text

    # ---------- ตรวจ ----------
    if "--check" in sys.argv:
        problems = []
        for p in pages:
            if len(p["title"]) > 70:
                problems.append(f'title ยาว {len(p["title"])}: {p["slug"]}')
            if len(p["description"]) > 165:
                problems.append(f'description ยาว {len(p["description"])}: {p["slug"]}')
            if p.get("kind") == "post" and p["slug"] in ("/", ""):
                problems.append("บทความใช้ slug ซ้ำกับหน้าแรก")

        dup = set()
        for p in pages:
            if p["slug"] in dup:
                problems.append(f"slug ซ้ำ: {p['slug']}")
            dup.add(p["slug"])

        # หน้าแรกต้องมีกล่องสถานะที่ script จะยิง API เอง
        home = rendered.get(ROOT / "index.html", "")
        if "data-address" not in home:
            problems.append("หน้าแรกไม่มี data-address สำหรับ script เช็คสถานะ")

        for path, text in rendered.items():
            # อนุญาต <script> ที่เป็น JSON-LD และ script เช็คสถานะ
            stripped = text.replace('<script type="application/ld+json">', "")
            stripped = re.sub(r"<script>.*?</script>", "", stripped, flags=re.DOTALL)
            if "<script>" in stripped:
                problems.append(f"พบ <script> ที่ไม่ได้ตั้งใจ: {path.relative_to(ROOT)}")

        print(f"หน้า: {len(pages)} | title สูงสุด {max(len(p['title']) for p in pages)} ตัวอักษร "
              f"| description สูงสุด {max(len(p['description']) for p in pages)} ตัวอักษร")
        print("RESULT:", "OK" if not problems else problems)
        return 0 if not problems else 1

    import time

    lastmod = time.strftime("%Y-%m-%d", time.gmtime())

    for path, text in rendered.items():
        write(path, text)

    write(ROOT / "robots.txt", build_robots(cfg))
    write(ROOT / "sitemap.xml", build_sitemap(cfg, pages, lastmod))
    write(ROOT / "manifest.webmanifest", build_manifest(cfg))

    # ---------- ลบ output เก่า ----------
    # ทุก index.html ใน repo มาจาก build.py — ตัวไหนไม่อยู่ในรอบนี้คือถูกเอาออกจาก config แล้ว
    # ไม่มีขั้นตอนนี้ การลบบทความจาก blog.json จะทิ้งโฟลเดอร์เก่าไว้ให้คนเข้าได้อยู่
    stale = [
        p for p in sorted(ROOT.rglob("index.html"))
        if ".git" not in p.parts and p not in rendered
    ]
    for p in stale:
        p.unlink()
        parent = p.parent
        if parent != ROOT and not any(parent.iterdir()):
            parent.rmdir()
        print(f"ลบไฟล์เก่า: {p.relative_to(ROOT)}")
    write(ROOT / "404.html", apply_base(build_404(cfg), cfg))

    for path in sorted(rendered):
        print(f"  {path.relative_to(ROOT)}")
    print(f"สร้างแล้ว: {len(rendered)} หน้า + robots.txt, sitemap.xml, manifest.webmanifest, 404.html")
    return 0


if __name__ == "__main__":
    sys.exit(main())
