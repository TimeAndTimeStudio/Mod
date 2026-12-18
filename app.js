/* ============================================================
   Time SMP Open World — app.js
   ------------------------------------------------------------
   อ่าน site.json / blog.json / monitor.json แล้ววาดหน้าในเบราว์เซอร์
   ไม่มีขั้นตอน build: แก้ config แล้วเปิดหน้าใหม่ก็เห็นทันที

   โครงหน้า HTML (index.html, about/, donate/, blog/, 404.html)
   มีแค่ <head> สำหรับ SEO + โครง header/main/footer ที่ว่างเปล่า
   ส่วนเนื้อหา เมนู footer และ JSON-LD ทั้งหมดมาจากไฟล์ config
   ============================================================ */

(function () {
	'use strict';

	var BLOG_PATH = '/';

	var body = document.body;
	var PAGE = body.getAttribute('data-page') || '/';

	/* ---------------------------------------------------------
	   ฐาน path — GitHub Pages ของโปรเจกต์อยู่ใต้ /Mod/
	   ไม่พิมพ์ /Mod/ ไว้ในโค้ด แต่คำนวณจาก path ของ style.css
	   ซึ่งทุกหน้าชี้ไปไฟล์เดียวกันที่รากของเว็บ
	   --------------------------------------------------------- */

	var BASE = (function () {
		var link = document.querySelector('link[rel="stylesheet"]');
		var href = link ? link.getAttribute('href') : 'style.css';
		try {
			return new URL(href, document.baseURI).href.replace(/[^/]*$/, '');
		} catch (e) {
			return '/';
		}
	})();

	function withBase(path) {
		return BASE + String(path).replace(/^\/+/, '');
	}

	/* ไฟล์ config ถูกแคชด้วย ETag/Last-Modified ของ Pages — เปิดซ้ำจึงได้ 304 และวาดหน้าไว
	   ถ้าต้องการดึงใหม่จริง ๆ ให้เปลี่ยนเลข ?v= ที่ <script src="app.js?v=..."> */
	function loadJSON(path) {
		return fetch(withBase(path), { cache: 'default' }).then(function (res) {
			if (!res.ok) throw new Error(path + ' → HTTP ' + res.status);
			return res.json();
		});
	}

	/* ---------------------------------------------------------
	   escape — ค่าจาก config ถูก escape ก่อนเสมอ
	   แล้วค่อยเปิดแท็กที่อนุญาตกลับ จึงแทรก <script> ไม่ได้
	   --------------------------------------------------------- */

	var ALLOWED = ['code', 'strong', 'em', 'b', 'i'];

	function esc(value) {
		return String(value === null || value === undefined ? '' : value)
			.replace(/&/g, '&amp;')
			.replace(/</g, '&lt;')
			.replace(/>/g, '&gt;');
	}

	function attr(value) {
		return esc(value).replace(/"/g, '&quot;');
	}

	function inline(value) {
		var text = esc(value);
		for (var i = 0; i < ALLOWED.length; i++) {
			var tag = ALLOWED[i];
			text = text
				.split('&lt;' + tag + '&gt;').join('<' + tag + '>')
				.split('&lt;/' + tag + '&gt;').join('</' + tag + '>');
		}
		return text;
	}

	/** ตัดแท็กออก เหลือข้อความล้วน — ใช้กับ meta และ JSON-LD */
	function plain(value) {
		return String(value === null || value === undefined ? '' : value)
			.replace(/<[^>]+>/g, '')
			.replace(/&quot;/g, '"')
			.replace(/&#39;/g, "'")
			.replace(/&lt;/g, '<')
			.replace(/&gt;/g, '>')
			.replace(/&amp;/g, '&');
	}

	/* --------------------------------------------------------- meta */

	function setAttr(selector, name, value) {
		var el = document.querySelector(selector);
		if (el) el.setAttribute(name, value);
	}

	function setText(selector, value) {
		var el = document.querySelector(selector);
		if (el) el.textContent = value;
	}

	function pageUrl(site, slug) {
		var root = String(site.url).replace(/\/$/, '');
		return slug === '/' ? root + '/' : root + slug;
	}

	/** เขียน title/meta/canonical ทับของเดิม — site.json เป็นตัวเดียวของเนื้อหา */
	function applyMeta(cfg, page) {
		var site = cfg.site;
		var url = page.url;

		document.title = page.title;
		setAttr('meta[name="description"]', 'content', page.description);
		setAttr('meta[name="keywords"]', 'content', site.keywords);
		setAttr('meta[name="author"]', 'content', site.author);
		setAttr('meta[name="theme-color"]', 'content', site.theme_color);

		setAttr('link[rel="canonical"]', 'href', url);
		setAttr('link[rel="alternate"][hreflang="th"]', 'href', url);
		setAttr('link[rel="alternate"][hreflang="x-default"]', 'href', url);

		var ogTitle = page.title;
		var ogDescription = page.og_description || page.description;
		var isPost = page.kind === 'post';

		setAttr('meta[property="og:type"]', 'content', isPost ? 'article' : 'website');
		setAttr('meta[property="og:locale"]', 'content', site.locale);
		setAttr('meta[property="og:site_name"]', 'content', site.name);
		setAttr('meta[property="og:title"]', 'content', ogTitle);
		setAttr('meta[property="og:description"]', 'content', ogDescription);
		setAttr('meta[property="og:url"]', 'content', url);
		setAttr('meta[property="og:image"]', 'content', site.url + site.icons.og);
		setAttr('meta[property="og:image:alt"]', 'content', page.og_alt || site.og_alt);

		setAttr('meta[name="twitter:title"]', 'content', ogTitle);
		setAttr('meta[name="twitter:description"]', 'content', page.description);
		setAttr('meta[name="twitter:image"]', 'content', site.url + site.icons.og);
	}

	/* ------------------------------------------------------ JSON-LD */

	function jsonldGraph(cfg, page) {
		var site = cfg.site;
		var org = cfg.org;
		var base = String(site.url).replace(/\/?$/, '/');
		var icons = site.icons;
		var kind = page.jsonld || 'page';

		var graph = [
			{
				'@type': 'WebSite',
				'@id': base + '#website',
				url: site.url,
				name: site.name,
				description: site.description,
				inLanguage: site.lang + '-TH',
				publisher: { '@id': base + '#org' }
			},
			{
				'@type': 'Organization',
				'@id': base + '#org',
				name: org.name,
				url: org.url,
				logo: {
					'@type': 'ImageObject',
					url: base + icons.large,
					width: 512,
					height: 512
				}
			}
		];

		if (kind === 'home') {
			graph.push({
				'@type': 'VideoGame',
				'@id': base + '#server',
				name: site.name,
				description: site.description,
				url: site.url,
				image: base + icons.og,
				gamePlatform: 'PC',
				genre: 'Massively Multiplayer',
				playMode: 'MultiPlayer',
				operatingSystem: 'Windows, macOS, Linux',
				applicationCategory: 'Game Server',
				publisher: { '@id': base + '#org' }
			});
			if (cfg.faq && cfg.faq.length) {
				graph.push({
					'@type': 'FAQPage',
					'@id': base + '#faq',
					mainEntity: cfg.faq.map(function (item) {
						return {
							'@type': 'Question',
							name: plain(item.q),
							acceptedAnswer: { '@type': 'Answer', text: plain(item.a) }
						};
					})
				});
			}
		} else if (kind === 'blog-index') {
			graph.push({
				'@type': 'Blog',
				'@id': base + '#blog',
				url: page.url,
				name: page.title,
				description: page.description,
				inLanguage: site.lang + '-TH',
				publisher: { '@id': base + '#org' }
			});
		} else if (kind === 'post') {
			graph.push({
				'@type': 'BlogPosting',
				'@id': page.url + '#post',
				url: page.url,
				headline: page.h1,
				description: page.description,
				datePublished: page.date,
				dateModified: page.date,
				inLanguage: site.lang + '-TH',
				author: { '@id': base + '#org' },
				publisher: { '@id': base + '#org' },
				mainEntityOfPage: page.url
			});
		} else {
			graph.push({
				'@type': 'WebPage',
				'@id': page.url + '#page',
				url: page.url,
				name: page.h1,
				description: page.description,
				inLanguage: site.lang + '-TH',
				isPartOf: { '@id': base + '#website' }
			});
		}

		return { '@context': 'https://schema.org', '@graph': graph };
	}

	function writeJsonLd(cfg, page) {
		var el = document.getElementById('jsonld');
		if (!el) return;
		el.textContent = JSON.stringify(jsonldGraph(cfg, page), null, 2);
	}

	/* ------------------------------------------------------- blocks */

	function table(rows, head, gap) {
		var html = '<table' + (gap ? ' class="table-gap"' : '') + '><tr>';
		for (var i = 0; i < head.length; i++) {
			html += '<th>' + inline(head[i]) + '</th>';
		}
		html += '</tr>';
		for (var r = 0; r < rows.length; r++) {
			var row = rows[r] || [];
			html += '<tr><td>' + inline(row[0]) + '</td><td>' + inline(row[1]) + '</td></tr>';
		}
		return html + '</table>';
	}

	function statusPending(host, port) {
		return (
			'<div class="status-panel pending" data-address="' + attr(host) +
			'" data-port="' + attr(port) + '">' +
			'<p class="status-head"><span class="dot" aria-hidden="true"></span>' +
			'<strong>กำลังเช็ค...</strong><span class="status-note"></span></p>' +
			'<p class="status-players">รอสักครู่</p>' +
			'</div>'
		);
	}

	/** กล่องที่อยู่ + กล่องสถานะ — ที่อยู่มาจาก monitor.json เท่านั้น */
	function blockJoin(b, ctx) {
		var monitor = ctx.monitor || {};
		var host = String(monitor.address || '').trim();
		var port = monitor.port || 25565;
		var html = '<section id="join"><div class="join">';

		if (b.address) {
			var label = b.address_label || 'ที่อยู่เซิร์ฟเวอร์';
			var address = host ? host + ':' + port : 'ยังไม่ประกาศ';
			/* กดที่ที่อยู่ = คัดลอกลงคลิปบอร์ด (ไม่มี action ที่ทำการได้ = แสดงเป็นข้อความเฉย ๆ) */
			var tag = host ? 'button' : 'span';
			html += '<div class="join-ip"><span class="label">' + inline(label) +
				'</span><' + tag + ' class="address"' +
				(host ? ' type="button" data-copy="' + attr(address) + '"' +
					' title="กดเพื่อคัดลอก" aria-label="คัดลอกที่อยู่ ' + attr(address) + '"' : '') +
				'>' + inline(address) + '</' + tag + '>' +
				'<span class="copy-hint" aria-hidden="true">กดเพื่อคัดลอก</span></div>';
		}

		var meta = b.meta || [];
		html += '<div class="join-meta">';
		for (var i = 0; i < meta.length; i++) {
			html += '<div>' + inline(meta[i].label) +
				' <strong>' + inline(meta[i].value) + '</strong></div>';
		}
		html += '</div></div>';

		if (host) html += statusPending(host, port);

		if (b.notice) {
			html += '<div class="notice"><p><strong>' + inline(b.notice.strong) +
				'</strong> ' + inline(b.notice.text) + '</p></div>';
		}

		if (b.links && b.links.length) {
			html += '<p class="more-links">';
			for (var l = 0; l < b.links.length; l++) {
				html += '<a href="' + attr(b.links[l].href) + '">' +
					inline(b.links[l].label) + '</a>';
			}
			html += '</p>';
		}

		return html + '</section>';
	}

	function blockLinks(b) {
		var html = '<section><h2>' + inline(b.title) + '</h2><ul class="page-links">';
		var items = b.items || [];
		for (var i = 0; i < items.length; i++) {
			html += '<li><a href="' + attr(items[i].href) + '">' + inline(items[i].label) +
				'</a><span>' + inline(items[i].note || '') + '</span></li>';
		}
		return html + '</ul></section>';
	}

	function blockSection(b, ctx) {
		var html = '<section><h2>' + inline(b.title) + '</h2>';
		if (b.lede) html += '<p class="lede">' + inline(b.lede) + '</p>';
		var inner = b.blocks || [];
		for (var i = 0; i < inner.length; i++) {
			html += renderBlock(inner[i], ctx);
		}
		return html + '</section>';
	}

	function blockSteps(b) {
		var html = '<ol class="steps">';
		var items = b.items || [];
		for (var i = 0; i < items.length; i++) {
			var step = items[i];
			html += '<li><strong>' + inline(step.title) + '</strong>';
			if (step.code) html += '<pre><code>' + inline(step.code) + '</code></pre>';
			html += inline(step.text) + '</li>';
		}
		return html + '</ol>';
	}

	function blockTable(b) {
		return table(b.rows || [], b.head || [], !!b.gap);
	}

	function blockNotice(b) {
		return '<div class="notice"><p>' + inline(b.text) + '</p></div>';
	}

	function blockProse(b) {
		return '<p class="prose">' + inline(b.text) + '</p>';
	}

	function blockPill(b) {
		return '<div class="status-line"><span class="pill">' + inline(b.label) +
			'</span><span>' + inline(b.note) + '</span></div>';
	}

	function blockPromises(b) {
		var html = '<div class="donate-box"><h3>' + inline(b.title) + '</h3><ul>';
		var items = b.items || [];
		for (var i = 0; i < items.length; i++) {
			html += '<li><strong>' + inline(items[i][0]) + '</strong> — ' +
				inline(items[i][1]) + '</li>';
		}
		return html + '</ul></div>';
	}

	function blockCredit(b) {
		return '<p class="credit">' + inline(b.text) + '</p>';
	}

	/** เครดิตที่มีลิงก์ repo — ประกอบเองจาก config ไม่รับ HTML ตรง ๆ */
	function blockRepoCredit(b, cfg) {
		var repo = cfg.org.repo;
		var parts = String(b.text).split('{repo}');
		var html = '<p class="credit">' + inline(parts[0]) +
			'<a href="' + attr(repo) + '" rel="noopener">' +
			inline(String(repo).replace('https://', '')) + '</a>';
		if (parts.length > 1) html += inline(parts.slice(1).join('{repo}'));
		return html + '</p>';
	}

	function blockPosts(b, ctx) {
		var limit = parseInt(b.limit, 10) || 3;
		var posts = (ctx.posts || []).slice(0, limit);
		if (!posts.length) return '';
		var blogCfg = ctx.cfg.blog || {};
		var title = b.title || blogCfg.list_heading || 'บทความล่าสุด';
		var html = '<section><h2>' + inline(title) + '</h2><ul class="page-links">';
		for (var i = 0; i < posts.length; i++) {
			html += '<li><a href="?p=' + attr(posts[i].slug) + '">' +
				inline(posts[i].title) + '</a><span>' + inline(posts[i].date) +
				' · ' + inline(posts[i].tag || '') + '</span></li>';
		}
		return html + '</ul></section>';
	}

	/* -------------------------------------------------- blog blocks */

	function blogBlocks(b, ctx) {
		switch (b.type) {
			case 'prose':
				return blockProse(b);
			case 'heading':
				return '<h2>' + inline(b.text) + '</h2>';
			case 'list': {
				var items = b.items || [];
				var html = '<ul class="post-list">';
				for (var i = 0; i < items.length; i++) html += '<li>' + inline(items[i]) + '</li>';
				return html + '</ul>';
			}
			case 'code':
				return '<pre><code>' + inline(b.text) + '</code></pre>';
			case 'quote':
				return '<blockquote><p>' + inline(b.text) + '</p></blockquote>';
			case 'table':
				return table(b.rows || [], b.head || [], !!b.gap);
			case 'image': {
				var src = withBase(b.src);
				var figure = '<figure class="post-image"><img src="' + attr(src) +
					'" alt="' + attr(b.alt || '') + '" loading="lazy">';
				if (b.caption) figure += '<figcaption>' + inline(b.caption) + '</figcaption>';
				return figure + '</figure>';
			}
			default:
				return '';
		}
	}

	function renderBlock(b, ctx) {
		if (!b) return '';
		switch (b.type) {
			case 'join':
				return blockJoin(b, ctx);
			case 'links':
				return blockLinks(b);
			case 'section':
				return blockSection(b, ctx);
			case 'steps':
				return blockSteps(b);
			case 'table':
				return blockTable(b);
			case 'notice':
				return blockNotice(b);
			case 'prose':
				return blockProse(b);
			case 'pill':
				return blockPill(b);
			case 'promises':
				return blockPromises(b);
			case 'credit':
				return blockCredit(b);
			case 'repo_credit':
				return blockRepoCredit(b, ctx.cfg);
			case 'posts':
				return blockPosts(b, ctx);
			default:
				return blogBlocks(b, ctx);
		}
	}

	/* ---------------------------------------------------- sections */

	function renderFaq(cfg, page) {
		if (!page.faq || !cfg.faq || !cfg.faq.length) return '';
		var html = '<section id="faq"><h2>' +
			inline(page.faq_heading || 'คำถามที่พบบ่อย') + '</h2><div class="faq">';
		for (var i = 0; i < cfg.faq.length; i++) {
			html += '<div class="faq-item"><h3>' + inline(cfg.faq[i].q) +
				'</h3><p>' + inline(cfg.faq[i].a) + '</p></div>';
		}
		return html + '</div></section>';
	}

	function renderIntro(page) {
		var html = '<div class="intro"><h1>' + inline(page.h1) + '</h1>';
		if (page.lede) html += '<p>' + inline(page.lede) + '</p>';
		html += '</div>';
		if (page.meta && page.meta.length) {
			html += '<div class="page-meta">';
			for (var i = 0; i < page.meta.length; i++) {
				if (page.meta[i]) html += '<span>' + inline(page.meta[i]) + '</span>';
			}
			html += '</div>';
		}
		return html;
	}

	/** บล็อกที่สร้างกล่อง <section> เองแล้ว — ไม่ต้องห่อซ้ำ */
	function isBoxed(type) {
		return type === 'section' || type === 'posts' || type === 'join';
	}

	/**
	 * วาดบล็อกทั้งหน้าโดยให้ทุกกลุ่มมีกล่องของตัวเอง
	 *
	 * กฎ:
	 *   - บล็อกที่สร้าง <section> เอง (section / posts / join) ปล่อยผ่าน
	 *   - ย่อหน้าติดกันรวมเป็นกล่องเดียว (อ่านต่อเนื่อง ไม่แตกทีละย่อหน้า)
	 *   - บล็อกอื่น (ตาราง / ป้ายสถานะ / สัญญา / หมายเหตุ) ได้กล่องของตัวเอง
	 *
	 * ก่อนหน้านี้ทุกอย่างถูกรวมเป็นกล่องเดียว หน้าอย่าง /donate/ จึงดูเหมือน
	 * "กล่องหาย" — เห็นเป็นพื้นขาวผืนเดียวไม่มีกล่องให้อ่านเป็นสัดส่วน
	 */
	function renderBlocks(blocks, ctx) {
		var out = '';
		var run = '';

		function flush() {
			if (run) {
				out += '<section class="flow">' + run + '</section>';
				run = '';
			}
		}

		for (var i = 0; i < (blocks || []).length; i++) {
			var b = blocks[i];
			if (!b) continue;
			if (isBoxed(b.type)) {
				flush();
				out += renderBlock(b, ctx);
			} else if (b.type === 'prose') {
				run += renderBlock(b, ctx);
			} else {
				flush();
				out += '<section class="flow">' + renderBlock(b, ctx) + '</section>';
			}
		}
		flush();
		return out;
	}

	function renderPage(cfg, page, ctx) {
		var html = renderIntro(page) + renderBlocks(page.blocks, ctx);
		html += renderFaq(cfg, page);
		paint(html, false);
		renderAside(cfg, page, ctx);
		applyMeta(cfg, page);
		writeJsonLd(cfg, page);
	}

	function paint(html, isPost) {
		var article = document.getElementById('article');
		if (!article) return;
		article.className = isPost ? 'post' : 'page';
		article.innerHTML = html;
		body.className = isPost ? 'post' : 'page';
		initCopy();
		initAsideCopy();
	}

	/* -------------------------------------------------------- blog */

	function sortedPosts(blog) {
		return (blog.posts || []).slice().sort(function (a, b) {
			if (a.date === b.date) return 0;
			return a.date < b.date ? 1 : -1;
		});
	}

	function renderBlogList(cfg, posts) {
		var b = cfg.blog;
		var page = {
			slug: BLOG_PATH,
			title: b.title,
			description: b.description,
			h1: b.heading,
			lede: b.lede,
			jsonld: 'blog-index',
			url: pageUrl(cfg.site, BLOG_PATH)
		};

		var html = renderIntro(page);
		if (!posts.length) {
			html += '<section><p class="prose">' + inline(b.empty) + '</p></section>';
		} else {
			html += '<section><h2>' + inline(b.list_heading || 'บทความล่าสุด') +
				'</h2><ul class="page-links">';
			for (var i = 0; i < posts.length; i++) {
				html += '<li><a href="?p=' + attr(posts[i].slug) + '">' +
					inline(posts[i].title) + '</a><span>' + inline(posts[i].date) +
					' · ' + inline(posts[i].tag || '') + '</span></li>';
			}
			html += '</ul></section>';
		}

		paint(html, false);
		renderAside(cfg, page, { monitor: ctxMonitor });
		applyMeta(cfg, page);
		writeJsonLd(cfg, page);
	}

	function renderBlogPost(cfg, post) {
		var site = cfg.site;
		var url = pageUrl(site, '/') + '?p=' + post.slug;
		var description = plain(post.lede || post.title);
		var blocks = post.blocks && post.blocks.length
			? post.blocks
			: [{ type: 'prose', text: post.lede || '' }];

		var page = {
			slug: '/',
			title: post.title + ' — ' + site.name,
			description: description,
			og_description: description,
			h1: post.title,
			lede: post.lede || '',
			meta: [post.date, post.tag || ''],
			jsonld: 'post',
			kind: 'post',
			date: post.date,
			url: url
		};

		var html = renderIntro(page) +
			renderBlocks(blocks, { cfg: cfg, posts: [], monitor: {} });

		paint(html, true);
		renderAside(cfg, page, { monitor: ctxMonitor });
		applyMeta(cfg, page);
		writeJsonLd(cfg, page);
	}

	/** ที่อยู่เซิร์ฟเวอร์สำหรับแถบข้างในหน้าบทความ (โหลดจาก boot) */
	var ctxMonitor = {};

	function renderBlog(cfg, blog) {
		var posts = sortedPosts(blog);
		var want = null;
		try {
			var query = new URLSearchParams(window.location.search).get('p');
			if (query) {
				for (var i = 0; i < posts.length; i++) {
					if (posts[i].slug === query) {
						want = posts[i];
						break;
					}
				}
			}
		} catch (e) {
			want = null;
		}
		if (want) renderBlogPost(cfg, want);
		else renderBlogList(cfg, posts);
	}

	/* --------------------------------------------------- chrome */

	function renderNav(cfg) {
		var nav = document.getElementById('site-nav');
		if (nav) {
			var html = '';
			for (var i = 0; i < cfg.nav.length; i++) {
				var item = cfg.nav[i];
				var active = item.href === PAGE ||
					(item.href !== '/' && PAGE.indexOf(item.href) === 0);
				html += '<a href="' + attr(withBase(item.href)) + '"' +
					(active ? ' aria-current="page"' : '') + '>' +
					inline(item.label) + '</a>';
			}
			nav.innerHTML = html;
		}
		syncDrawerNav();

		// โลโก้เป็นภาพ PNG ใน HTML (assets/logo-crop.png) — ไม่เขียนทับด้วยข้อความ
		var logo = document.querySelector('.logo a');
		if (logo) logo.setAttribute('href', withBase('/'));
	}

	function renderFooter(cfg) {
		var foot = document.getElementById('foot');
		if (!foot) return;

		var parts = [
			'<a href="' + attr(cfg.org.repo) + '" rel="noopener">' +
			inline(cfg.footer.source_label) + '</a> (' + attr(cfg.org.license) + ')'
		];
		if (cfg.footer.blog && cfg.blog) {
			parts.push('<a href="' + attr(withBase('/')) + '">' +
				inline(cfg.footer.blog) + '</a>');
		}
		parts.push(inline(cfg.footer.disclaimer));

		foot.innerHTML = '<p>' + inline(cfg.footer.line1) + '</p><p>' +
			parts.join(' · ') + '</p>';
	}

	/* ------------------------------------------------------ menu */

	/* เมนูแบบ 2b2t: จอใหญ่เห็นแถบเมนูตลอด จอเล็กเหลือปุ่มสามขีด
	   กดแล้วเปิดลิ้นชักเลื่อนเข้าจากซ้าย พร้อมฉากหลังเบลอ */
	function initMenu() {
		var toggle = document.querySelector('.nav-toggle');
		var drawer = document.getElementById('nav-drawer');
		if (!toggle || !drawer) return;
		if (drawer.getAttribute('data-menu-ready') === 'true') return;
		drawer.setAttribute('data-menu-ready', 'true');

		var panel = drawer.querySelector('.nav-panel');
		var open = false;

		function setOpen(want) {
			open = !!want;
			if (open) {
				drawer.hidden = false;
				// ให้เบราว์เซอร์วาดสถานะเริ่มต้นก่อน อนิเมชันเลื่อนเข้าจึงเล่นจริง
				drawer.offsetWidth;
				drawer.classList.add('open');
			} else {
				drawer.classList.remove('open');
			}
			toggle.setAttribute('aria-expanded', open ? 'true' : 'false');
			toggle.setAttribute('aria-label', open ? 'ปิดเมนู' : 'เปิดเมนู');
			document.body.classList.toggle('nav-open', open);
		}

		// ปิดแล้วค่อยซ่อน ไม่งั้นอนิเมชันเลื่อนออกไม่ทันเห็น
		drawer.addEventListener('transitionend', function (event) {
			if (!open && event.target === panel) drawer.hidden = true;
		});

		toggle.addEventListener('click', function (event) {
			if (event && typeof event.preventDefault === 'function') event.preventDefault();
			setOpen(!open);
		});

		drawer.addEventListener('click', function (event) {
			var target = event.target;
			while (target && target !== drawer) {
				if (target.getAttribute && target.getAttribute('data-nav-close') !== null) {
					setOpen(false);
					return;
				}
				target = target.parentNode;
			}
		});

		document.addEventListener('keydown', function (event) {
			if (event.key === 'Escape' && open) setOpen(false);
		});

		window.addEventListener('resize', function () {
			if (window.innerWidth > 720 && open) setOpen(false);
		});

		initMenuCopy(drawer);
	}

	/** ที่อยู่ในลิ้นชัก: กดแล้วคัดลอก เหมือนปุ่มที่อยู่ในแถบข้าง */
	function initMenuCopy(drawer) {
		var button = drawer.querySelector('[data-nav-address]');
		if (!button) return;
		var hint = drawer.querySelector('.nav-copy-hint');

		button.addEventListener('click', function () {
			var text = button.getAttribute('data-copy') || '';
			var label = button.querySelector('.nav-copy-text');
			function done(okCopy) {
				if (hint) hint.textContent = okCopy ? 'คัดลอกแล้ว' : 'คัดลอกไม่ได้';
				setTimeout(function () {
					if (hint) hint.textContent = 'กดเพื่อคัดลอก';
					if (label) label.textContent = text;
				}, 2000);
			}
			if (navigator.clipboard && navigator.clipboard.writeText) {
				navigator.clipboard.writeText(text).then(function () {
					done(true);
				}, function () {
					done(false);
				});
			} else {
				done(false);
			}
		});
	}

	/** เมนูในลิ้นชักใช้รายการเดียวกับแถบเมนูบนหัวเว็บ */
	function syncDrawerNav() {
		var src = document.getElementById('site-nav');
		var dst = document.getElementById('nav-drawer-links');
		if (src && dst) dst.innerHTML = src.innerHTML;
	}

	/** จำนวนผู้เล่นในลิ้นชัก อัปเดตจากกล่องสถานะในแถบข้าง */
	function syncDrawerStatus() {
		var drawer = document.getElementById('nav-drawer');
		if (!drawer) return;
		var line = drawer.querySelector('.nav-panel-online');
		var note = line ? line.querySelector('.nav-panel-note') : null;
		var panel = document.querySelector('.status-panel');
		if (!line || !note || !panel) return;

		var online = panel.classList.contains('online');
		var players = panel.querySelector('.status-players');
		var count = players ? players.textContent : '';
		line.className = 'nav-panel-online ' + (online ? 'online' : 'offline');
		line.firstChild;
		var strong = line.querySelector('strong');
		if (strong) strong.textContent = online ? 'ออนไลน์' : 'ออฟไลน์';
		// จำนวนผู้เล่นอยู่บรรทัดเดียว ไม่ต้องมีรายชื่อ เหมือนกล่องสถานะ
		note.textContent = count || 'รอสักครู่';
	}

	/** ที่อยู่ในลิ้นชักได้ค่าจากแถบข้าง (monitor.json) */
	function syncDrawerAddress() {
		var drawer = document.getElementById('nav-drawer');
		if (!drawer) return;
		var button = drawer.querySelector('[data-nav-address]');
		var source = document.querySelector('.aside-address[data-copy]');
		if (!button || !source) return;
		var text = source.getAttribute('data-copy') || '';
		button.setAttribute('data-copy', text);
		var label = button.querySelector('.nav-copy-text');
		if (label) label.textContent = text;
		button.hidden = !text;
	}

	/** ปุ่มที่อยู่: กดแล้วคัดลอก — ข้อความบนปุ่มเปลี่ยนชั่วครู่เป็น "คัดลอกแล้ว" */
	function initCopy() {
		var buttons = document.querySelectorAll('.address[data-copy]');
		Array.prototype.forEach.call(buttons, function (button) {
			var text = button.getAttribute('data-copy') || '';
			var hint = button.parentNode
				? button.parentNode.querySelector('.copy-hint')
				: null;
			var original = hint ? hint.textContent : '';

			function done(okCopy) {
				if (!hint) return;
				hint.textContent = okCopy ? 'คัดลอกแล้ว' : 'คัดลอกไม่ได้ — เลือกข้อความแล้วกด Ctrl+C';
				hint.className = 'copy-hint ' + (okCopy ? 'copied' : 'failed');
				button.setAttribute('data-copied', okCopy ? 'true' : 'false');
				setTimeout(function () {
					hint.textContent = original;
					hint.className = 'copy-hint';
					button.removeAttribute('data-copied');
				}, 2000);
			}

			function fallback() {
				var area = document.createElement('textarea');
				area.value = text;
				area.setAttribute('readonly', 'readonly');
				area.style.position = 'fixed';
				area.style.top = '-1000px';
				document.body.appendChild(area);
				var picked = false;
				try {
					area.select();
					picked = document.execCommand('copy');
				} catch (e) {
					picked = false;
				}
				document.body.removeChild(area);
				done(!!picked);
			}

			button.addEventListener('click', function () {
				if (navigator.clipboard && navigator.clipboard.writeText) {
					navigator.clipboard.writeText(text).then(function () {
						done(true);
					}, fallback);
				} else {
					fallback();
				}
			});
		});
	}

	/** ปุ่มที่อยู่ในแถบข้าง: กดแล้วคัดลอก พร้อมเปลี่ยนคำใบ้ชั่วครู่ */
	function initAsideCopy() {
		var buttons = document.querySelectorAll('.aside-address[data-copy]');
		Array.prototype.forEach.call(buttons, function (button) {
			var text = button.getAttribute('data-copy') || '';
			var hint = button.parentNode
				? button.parentNode.querySelector('.aside-hint')
				: null;
			var original = hint ? hint.textContent : '';

			function done(okCopy) {
				if (!hint) return;
				hint.textContent = okCopy ? 'คัดลอกแล้ว' : 'คัดลอกไม่ได้';
				hint.className = 'aside-hint ' + (okCopy ? 'copied' : 'failed');
				setTimeout(function () {
					hint.textContent = original;
					hint.className = 'aside-hint';
				}, 2000);
			}

			function fallback() {
				var area = document.createElement('textarea');
				area.value = text;
				area.setAttribute('readonly', 'readonly');
				area.style.position = 'fixed';
				area.style.top = '-1000px';
				document.body.appendChild(area);
				var picked = false;
				try {
					area.select();
					picked = document.execCommand('copy');
				} catch (e) {
					picked = false;
				}
				document.body.removeChild(area);
				done(!!picked);
			}

			button.addEventListener('click', function () {
				if (navigator.clipboard && navigator.clipboard.writeText) {
					navigator.clipboard.writeText(text).then(function () {
						done(true);
					}, fallback);
				} else {
					fallback();
				}
			});
		});
	}

	/* --------------------------------------------------- sidebar */

	/**
	 * แผงข้างแบบ 2b2t: กล่องที่อยู่ + สถานะ รวมเป็นกล่องเดียว สูงเท่ากล่องเนื้อหา
	 * ใช้ข้อมูลชุดเดียวกับ blockJoin (monitor.json) ไม่ดึงซ้ำ
	 */
	function renderAside(cfg, page, ctx) {
		var aside = document.getElementById('aside');
		if (!aside) return;
		var join = null;
		for (var i = 0; i < (page.blocks || []).length; i++) {
			if (page.blocks[i] && page.blocks[i].type === 'join') {
				join = page.blocks[i];
				break;
			}
		}
		var monitor = ctx.monitor || {};
		var host = String(monitor.address || '').trim();
		var port = monitor.port || 25565;
		var address = host ? host + ':' + port : 'ยังไม่ประกาศ';
		var label = (join && join.address_label) || 'ที่อยู่เซิร์ฟเวอร์';

		var html = '<div class="aside-box"><h2>Time SMP</h2>' +
			'<p class="aside-desc">' + inline(cfg.site.description || '') + '</p><hr>' +
			'<p class="aside-label">' + inline(label) + '</p>';

		html += '<' + (host ? 'button' : 'span') + ' class="aside-address"' +
			(host ? ' type="button" data-copy="' + attr(address) + '"' +
				' title="กดเพื่อคัดลอก" aria-label="คัดลอกที่อยู่ ' + attr(address) + '"' : '') +
			'>' + inline(address) + '</' + (host ? 'button' : 'span') + '>';
		html += '<span class="aside-hint" aria-hidden="true">กดเพื่อคัดลอก</span>';

		// แถบข้างใช้ meta จาก server ถ้ามี ไม่งั้นใช้ของบล็อก join เดิม
		var meta = (cfg.server && cfg.server.meta) || (join && join.meta) || [];
		for (var m = 0; m < meta.length; m++) {
			html += '<p class="aside-meta">' + inline(meta[m].label) +
				' <strong>' + inline(meta[m].value) + '</strong></p>';
		}

		// กล่องสถานะอยู่ในแถบข้างทุกหน้า — หน้าแรกไม่มีบล็อกที่อยู่แล้ว
		if (host) {
			html += '<div class="status-panel pending" data-address="' + attr(host) +
				'" data-port="' + attr(port) + '">' +
				'<p class="status-head"><span class="dot" aria-hidden="true"></span>' +
				'<strong>กำลังเช็ค...</strong><span class="status-note"></span></p>' +
				'<p class="status-players">รอสักครู่</p></div>';
		}

		html += '</div>';
		aside.innerHTML = html;
		aside.className = 'aside';

		// ลิ้นชักใช้ที่อยู่และจำนวนผู้เล่นชุดเดียวกับแถบข้าง
		syncDrawerAddress();
		syncDrawerStatus();
	}

	/* ------------------------------------------------------ hero */

	function pickImage(images, index, done) {
		if (index >= images.length) {
			done(null);
			return;
		}
		var probe = new Image();
		probe.onload = function () {
			done(images[index]);
		};
		probe.onerror = function () {
			pickImage(images, index + 1, done);
		};
		probe.src = withBase(images[index]);
	}

	/** ภาพเซิร์ฟเวอร์เป็นพื้นหลังหน้า — ใส่ไฟล์ใน assets/shots/ แล้วระบุใน site.json */
	function applyHero(cfg) {
		var hero = cfg.hero;
		if (!hero || !hero.images || !hero.images.length) return;
		var pages = hero.pages || ['/'];
		if (pages.indexOf(PAGE) < 0) return;

		pickImage(hero.images, 0, function (src) {
			if (!src) return;
			var main = document.getElementById('top');
			if (!main) return;
			var layer = document.createElement('div');
			layer.className = 'hero';
			layer.setAttribute('aria-hidden', 'true');
			layer.style.backgroundImage = 'url("' + src + '")';
			if (hero.position) layer.style.backgroundPosition = hero.position;
			if (hero.opacity !== undefined && hero.opacity !== null) {
				layer.style.setProperty('--hero-opacity', String(hero.opacity));
			}
			main.insertBefore(layer, main.firstChild);
		});
	}

	/* ---------------------------------------------------- status */

	function initStatus() {
		var panels = document.querySelectorAll('.status-panel[data-address]');
		if (!panels.length) return;
		var api = 'https://api.mcsrvstat.us/3/';

		Array.prototype.forEach.call(panels, function (panel) {
			var host = panel.getAttribute('data-address');
			var port = panel.getAttribute('data-port');
			if (!host) return;

			function fail(title, note, why) {
				panel.className = 'status-panel offline';
				panel.innerHTML =
					'<p class="status-head"><span class="dot" aria-hidden="true"></span>' +
					'<strong>' + title + '</strong></p>' +
					(why ? '<p class="status-why">' + why + '</p>' : '');
				syncDrawerStatus();
			}

			fetch(api + host + ':' + port)
				.then(function (res) {
					return res.json();
				})
				.then(function (data) {
					var online = !!data.online;
					var players = data.players || {};
					var current = players.online;
					var max = players.max;
					var total = current !== null && current !== undefined
						? (max !== null && max !== undefined ? current + '/' + max : String(current))
						: null;
					// แสดงแค่จำนวนผู้เล่น — ไม่แสดงรายชื่อ
					var message;
					if (!online) {
						message = 'ไม่ตอบสนอง';
					} else if (!total) {
						message = 'ไม่ทราบจำนวนผู้เล่น';
					} else if (!current) {
						message = 'ยังไม่มีคนเล่น · ' + total;
					} else {
						message = 'ผู้เล่น ' + total;
					}

					panel.className = 'status-panel ' + (online ? 'online' : 'offline');
					panel.innerHTML =
						'<p class="status-head"><span class="dot" aria-hidden="true"></span>' +
						'<strong>' + (online ? 'ออนไลน์' : 'ออฟไลน์') + '</strong></p>' +
						'<p class="status-players">' + message + '</p>';
					syncDrawerStatus();
				})
				.catch(function () {
					fail('ออฟไลน์', 'ต่อ API ไม่ได้', 'ไม่สามารถเช็คสถานะได้ในตอนนี้');
					syncDrawerStatus();
				});
		});
	}

	/* ------------------------------------------------------- boot */

	function findPage(cfg) {
		var pages = cfg.pages || [];
		for (var i = 0; i < pages.length; i++) {
			if (pages[i].slug === PAGE) {
				// url ของหน้า config ยังไม่มี — คำนวณจาก site.url เหมือนที่ build เคยทำ
				var found = {};
				for (var key in pages[i]) {
					if (Object.prototype.hasOwnProperty.call(pages[i], key)) {
						found[key] = pages[i][key];
					}
				}
				found.url = pageUrl(cfg.site, found.slug);
				return found;
			}
		}
		return null;
	}

	/**
	 * ที่อยู่ในแถบข้างทุกหน้า (แบบ 2b2t) จึงอ่าน monitor.json ทุกหน้า
	 * แต่กล่องสถานะที่ยิง API ยังมีเฉพาะหน้าที่มีบล็อก join — หน้าอื่นไม่ยิง API
	 */
	function needsMonitor() {
		return true;
	}

	function isBlogPage() {
		return PAGE === '/' || PAGE === BLOG_PATH;
	}

	function needsBlog(page) {
		if (isBlogPage()) return true;
		if (!page || !page.blocks) return false;
		for (var i = 0; i < page.blocks.length; i++) {
			if (page.blocks[i] && page.blocks[i].type === 'posts') return true;
		}
		return false;
	}

	function showLoadError(message) {
		var article = document.getElementById('article');
		if (!article) return;
		article.innerHTML =
			'<section><h1>โหลดข้อมูลไม่สำเร็จ</h1>' +
			'<p class="prose">เปิดหน้าใหม่อีกครั้ง ถ้ายังไม่ได้ ให้ลองใหม่ภายหลัง</p>' +
			'<p class="prose">' + inline(message) + '</p></section>';
	}

	/* อนิเมชันโหลดต้องได้เล่นเต็มหนึ่งวินาทีทุกครั้งก่อนเนื้อหาจริงจะขึ้น
	   แม้ข้อมูลจะมาจากแคชและมาถึงทันที — ไม่งั้นหน้าเว็บจะกะพริบ
	   และถ้าเน็ตช้ากว่าหนึ่งวินาทีก็ขึ้นทันทีที่ข้อมูลมา ไม่ต้องรอเพิ่ม */
	var MIN_LOADING_MS = 1000;

	/* กล่องโหลดอยู่ใน HTML ตั้งแต่ก่อนสคริปต์รัน จึงเริ่มนับตั้งแต่นำทางมาแล้ว
	   ไม่ใช่ตั้งแต่ boot() — ถ้านับจาก boot จะได้เวลาจริงน้อยกว่าหนึ่งวินาที */
	var LOAD_STARTED_AT = (function () {
		try {
			if (typeof performance !== 'undefined' && performance.now) {
				return Date.now() - performance.now();
			}
		} catch (e) {
			/* performance ถูกปิด (บางเบราว์เซอร์โหมดส่วนตัว) — ใช้เวลาปัจจุบันแทน */
		}
		return Date.now();
	})();

	function holdLoading() {
		var left = MIN_LOADING_MS - (Date.now() - LOAD_STARTED_AT);
		if (left <= 0) return Promise.resolve();
		return new Promise(function (resolve) {
			setTimeout(resolve, left);
		});
	}

	function boot() {
		initMenu();

		var page = null;

		var monitorPromise = needsMonitor()
			? loadJSON('monitor.json').catch(function () {
					return {};
			  })
			: Promise.resolve({});

		/* site.json กับ blog.json ไม่ได้ขึ้นต่อกัน — ยิงพร้อมกันเลย
		   กล่องโหลดจึงอยู่แค่รอบ network จริง ไม่ใช่ผลบวกของสองรอบ */
		var sitePromise = loadJSON('site.json');
		var isBlog = isBlogPage();
		var blogPromise = isBlog
			? loadJSON('blog.json').catch(function () {
					return { posts: [] };
			  })
			: null;

		Promise.all([
			sitePromise,
			monitorPromise,
			blogPromise || Promise.resolve(null)
		])
			.then(function (first) {
				var cfg = first[0];
				page = findPage(cfg);

				// หน้าที่ไม่ใช่ blog และไม่ได้ฝัง block posts ก็ไม่ต้องรอ blog.json
				if (blogPromise) return first;
				if (!needsBlog(page)) return [cfg, first[1], { posts: [] }];

				return loadJSON('blog.json')
					.catch(function () {
						return { posts: [] };
					})
					.then(function (posts) {
						return [cfg, first[1], posts];
					});
			})
			.then(function (result) {
				return holdLoading().then(function () {
					return result;
				});
			})
			.then(function (result) {
				var cfg = result[0];
				var monitor = result[1];
				var blog = result[2];

				renderNav(cfg);
				renderFooter(cfg);

				ctxMonitor = monitor;
				if (isBlog) {
					renderBlog(cfg, blog);
				} else if (page) {
					renderPage(cfg, page, {
						cfg: cfg,
						monitor: monitor,
						posts: sortedPosts(blog)
					});
				}

				applyHero(cfg);
				initStatus();
				syncDrawerStatus();
			})
			.catch(function (error) {
				showLoadError(error && error.message ? error.message : String(error));
			});
	}

	if (document.readyState === 'loading') {
		document.addEventListener('DOMContentLoaded', boot);
	} else {
		boot();
	}
})();
