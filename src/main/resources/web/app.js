(function () {
  "use strict";

  var TOKEN = new URLSearchParams(location.search).get("token") || "";
  var REFRESH_MS = __REFRESH_MS__;
  var PAGE = document.body.getAttribute("data-page") || "index";
  var range = "24h";
  var salesRange = "24h";
  var chartRange = "24h";
  var incomeRange = "24h";
  var feeRange = "24h";
  var ledgerRange = "7d";
  var ledgerData = null;
  var ledgerPlayersSig = "";
  var salesChartData = null;
  var chartItemsSig = "";
  var historyData = null;
  var lastStatus = null;
  var powerData = null;
  var distanceRange = "30d";
  var distanceData = null;

  var LEVEL_COLORS = {
    Idle: "#3ddc97", Light: "#8fe0c0", Normal: "#5b8cff",
    Busy: "#f4c44e", Heavy: "#f29d4e", Overloaded: "#ef6b6b", Disabled: "#8b98bf"
  };

  function withToken(url) {
    if (!TOKEN) return url;
    return url + (url.indexOf("?") >= 0 ? "&" : "?") + "token=" + encodeURIComponent(TOKEN);
  }
  function $(id) { return document.getElementById(id); }
  function esc(s) {
    return String(s == null ? "" : s).replace(/[&<>"']/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
  }
  function setHTML(id, html) { var el = $(id); if (el) el.innerHTML = html; }
  function setText(id, text) { var el = $(id); if (el) el.textContent = text; }
  function fmtDur(sec) {
    sec = Math.max(0, Math.floor(sec || 0));
    var d = Math.floor(sec / 86400), h = Math.floor((sec % 86400) / 3600),
        m = Math.floor((sec % 3600) / 60), s = sec % 60;
    if (d) return d + "d " + h + "h";
    if (h) return h + "h " + m + "m";
    if (m) return m + "m " + s + "s";
    return s + "s";
  }
  function fmtNum(v, digits) {
    if (v == null || isNaN(v)) return "-";
    return Number(v).toFixed(digits == null ? 2 : digits);
  }
  function fmtMoney(v, currency) {
    if (v == null || isNaN(v)) return "-";
    return Number(v).toFixed(2) + " " + (currency || "");
  }
  function fmtTime(ts) {
    return new Date(ts).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
  }
  function shortName(id) {
    if (!id) return "unknown";
    var i = String(id).indexOf(":");
    return i >= 0 ? String(id).slice(i + 1) : String(id);
  }
  function tagClass(label) {
    if (label === "lobby") return "world-tag lobby";
    if (label === "main") return "world-tag main";
    return "world-tag other";
  }
  function levelClass(level) {
    return "lvl-" + String(level || "disabled").toLowerCase();
  }
  function avatarHue(name) {
    var h = 0;
    for (var i = 0; i < name.length; i++) h = (h * 31 + name.charCodeAt(i)) % 360;
    return h;
  }
  function setConn(ok, paused) {
    var pill = $("live-pill");
    if (pill) pill.className = "live-pill" + (ok ? " on" : "") + (paused ? " paused" : "");
    setText("conn", !ok ? "Disconnected" : (paused ? "Paused · empty" : "Live"));
  }

  /* ---------------- live status ---------------- */

  function renderHost(h) {
    if (!h) return;
    var cells = [
      ["CPU", h.cpuModel || "-"],
      ["Cores", h.cores || "-"],
      ["OS", h.os || "-"],
      ["Java", h.javaVersion || "-"],
      ["System CPU", fmtNum(h.systemCpuPercent, 1) + " %"],
      ["Load 1 / 5 / 15", fmtNum(h.load1, 2) + " / " + fmtNum(h.load5, 2) + " / " + fmtNum(h.load15, 2)],
      ["CPU temp", fmtNum(h.cpuTempC, 1) + " \u00b0C"],
      ["RAM", fmtNum(h.ramUsedMb, 0) + " / " + fmtNum(h.ramTotalMb, 0) + " MB"],
      ["Disk", fmtNum(h.diskUsedGb, 1) + " / " + fmtNum(h.diskTotalGb, 1) + " GB"],
      ["Host uptime", fmtDur(h.hostUptimeSec)]
    ];
    setHTML("host-grid", cells.map(function (c) {
      return '<div class="host-cell"><span>' + esc(c[0]) + '</span><b title="' + esc(c[1]) + '">' + esc(c[1]) + '</b></div>';
    }).join(""));
  }

  function renderPowerLive(p) {
    if (!p) return;
    setHTML("p-watts", fmtNum(p.watts, 0) + ' <small>W</small>');
    var badge = $("p-level");
    if (badge) {
      badge.textContent = p.level || "-";
      badge.className = "load-badge " + levelClass(p.level);
    }
    var gauge = $("p-gauge");
    if (gauge) gauge.style.width = Math.max(2, Math.min(100, (p.watts / 150) * 100)).toFixed(1) + "%";
    setText("p-cpu", fmtNum(p.cpuWatts, 1) + " W");
    setText("p-platform", fmtNum(p.platformWatts, 0) + " W");
    setText("p-psu", fmtNum((p.psuEfficiency || 0) * 100, 0) + " %");
    setText("p-price", fmtMoney(p.pricePerKwh, p.currency) + " / kWh");
  }

  function renderStatus(d) {
    lastStatus = d;
    var s = d.server || {};
    var host = d.host || {};
    var power = d.power || {};
    var paused = !!s.paused;
    setConn(true, paused);

    setText("s-players", s.playersOnline == null ? "-" : s.playersOnline);
    setText("s-players-sub", (d.players || []).length + " listed");
    setHTML("s-tps", fmtNum(s.tps, 2));
    setHTML("s-mspt", fmtNum(s.mspt, 1) + " <small>ms</small>");
    setHTML("s-cpu", fmtNum(s.cpuPercent, 1) + " <small>%</small>");
    setHTML("s-mem", fmtNum(s.heapUsedMb, 0) + " <small>/ " + fmtNum(s.heapMaxMb, 0) + " MB</small>");
    setText("s-mem-sub", "heap used \u00b7 RSS " + fmtNum(s.rssMb, 0) + " MB");
    setHTML("s-power", fmtNum(power.watts, 0) + " <small>W</small>");
    setText("s-power-sub", (power.level || "-") + " load");
    var loadEl = $("s-load");
    if (loadEl) {
      loadEl.textContent = power.level || "-";
      loadEl.style.color = LEVEL_COLORS[power.level] || "var(--text)";
    }
    setText("s-load-sub", paused
      ? "server paused (empty)"
      : "system CPU " + fmtNum(host.systemCpuPercent, 1) + "%");
    setText("s-uptime", fmtDur(s.uptimeSec));
    setText("s-view", s.viewDistance == null ? "-" : String(s.viewDistance));
    setText("s-sim", s.simulationDistance == null ? "-" : String(s.simulationDistance));
    setText("updated", (paused ? "Paused · " : "Updated ")
      + new Date(d.ts).toLocaleTimeString());

    renderHost(host);
    renderPowerLive(power);

    var worlds = d.worlds || [];
    setText("world-total", worlds.length + " active world(s)");
    var wcards = worlds.map(function (w) {
      var pct = Math.max(2, Math.min(100, (w.mspt / 50) * 100));
      var icon = w.phase === "night" ? "\uD83C\uDF19" : "\u2600";
      var clock = w.time ? ('<div class="wc-clock">' + icon + ' ' + esc(w.time)
        + ' <small>\u0e27\u0e31\u0e19\u0e17\u0e35\u0e48 ' + esc(w.day) + '</small></div>') : '';
      return '<div class="world-card">' +
        '<div class="wc-head"><span class="' + tagClass(w.label) + '">' + esc(w.label) + '</span>' +
        '<span class="wc-players">' + w.players + '<small>players</small></span></div>' +
        clock +
        '<div class="wc-metrics">' +
          '<div><span>MSPT</span><b>' + fmtNum(w.mspt, 2) + '</b></div>' +
          '<div><span>P95</span><b>' + fmtNum(w.msptP95, 2) + '</b></div>' +
          '<div><span>Chunks</span><b>' + w.chunks + '</b></div>' +
          '<div><span>Entities</span><b>' + w.entities + '</b></div>' +
        '</div>' +
        '<div class="wc-bar"><i style="width:' + pct.toFixed(1) + '%"></i></div>' +
      '</div>';
    }).join("");
    setHTML("world-cards", wcards || '<div class="empty">No worlds loaded.</div>');

    var players = d.players || [];
    var pcards = players.map(function (p) {
      var hue = avatarHue(p.name);
      var area = p.area ? ("Claim " + p.area.id + (p.area.owner ? " \u00b7 " + p.area.owner : "")) : "Wilderness";
      var hp = Math.max(0, Math.min(100, (p.health / 20) * 100));
      var food = Math.max(0, Math.min(100, (p.food / 20) * 100));
      var recent = (p.recent || []).map(function (a) {
        return '<li><b>' + esc(a.type) + '</b> ' + esc(a.detail) + ' \u00b7 ' + a.agoSec + 's ago</li>';
      }).join("");
      return '<div class="player-card">' +
        '<div class="pc-top">' +
          '<div class="avatar" style="background:linear-gradient(135deg,hsl(' + hue + ' 70% 55%),hsl(' + ((hue + 50) % 360) + ' 70% 45%))">' +
            esc(p.name.charAt(0).toUpperCase()) + '</div>' +
          '<div class="pc-id"><div class="pc-name">' + esc(p.name) + '</div>' +
            '<div class="pc-world"><span class="' + tagClass(p.world) + '">' + esc(p.world) + '</span>' +
            '<span class="pc-area">' + esc(area) + '</span></div></div>' +
          '<div class="pc-ping"><b>' + p.pingMs + '</b>ms</div>' +
        '</div>' +
        '<div class="pc-doing">' + esc(p.doing) + '</div>' +
        '<div class="bar-row"><span class="lbl">HP</span><div class="bar hp"><i style="width:' + hp.toFixed(1) + '%"></i></div><b>' + fmtNum(p.health, 1) + '</b></div>' +
        '<div class="bar-row"><span class="lbl">Food</span><div class="bar food"><i style="width:' + food.toFixed(1) + '%"></i></div><b>' + p.food + '</b></div>' +
        '<div class="pc-chips">' +
          '<span class="chip">' + esc(shortName(p.biome)) + '</span>' +
          '<span class="chip">' + esc(p.gameMode) + '</span>' +
          '<span class="chip">XP ' + (p.xpLevel == null ? 0 : p.xpLevel) + '</span>' +
          '<span class="chip">Saturation ' + fmtNum(p.saturation, 1) + '</span>' +
          '<span class="chip">Online ' + fmtDur(p.onlineSec) + '</span>' +
          '<span class="chip">AFK ' + fmtDur(p.afkSec) + '</span>' +
        '</div>' +
        (recent ? '<ul class="recent">' + recent + '</ul>' : "") +
      '</div>';
    }).join("");
    setHTML("player-cards", pcards || '<div class="empty">No players online.</div>');

    var threads = (d.threads || []).map(function (t) {
      var pct = Math.max(0, Math.min(100, t.cpuPercent || 0));
      return '<div class="row"><div class="grow"><div class="name">' + esc(t.group) +
        ' <span class="state">' + esc(t.state) + '</span></div>' +
        '<div class="mini-bar"><i style="width:' + pct.toFixed(1) + '%"></i></div></div>' +
        '<div class="val">' + fmtNum(t.cpuPercent, 2) + '%</div></div>';
    }).join("");
    setHTML("threads", threads || '<div class="empty">No thread data.</div>');

    var procs = (d.processes || []).map(function (p) {
      return '<div class="row"><div class="grow"><div class="name">' + esc(p.name) +
        ' <span class="state">pid ' + p.pid + '</span></div></div>' +
        '<div class="val">' + fmtNum(p.cpuPercent, 1) + '%</div>' +
        '<div class="sub">' + Math.round(p.rssMb) + ' MB</div></div>';
    }).join("");
    setHTML("processes", procs || '<div class="empty">Process list disabled or unavailable.</div>');
  }

  function fetchStatus() {
    fetch(withToken("/api/status"), { cache: "no-store" })
      .then(function (r) { if (!r.ok) throw new Error(String(r.status)); return r.json(); })
      .then(renderStatus)
      .catch(function () {
        setConn(false);
        setText("updated", "No connection");
      });
  }

  function fetchPower() {
    fetch(withToken("/api/power"), { cache: "no-store" })
      .then(function (r) { if (!r.ok) throw new Error(String(r.status)); return r.json(); })
      .then(function (p) {
        powerData = p;
        renderPowerLive(p);
        setHTML("e-day-kwh", fmtNum(p.dayKwh, 3) + " <small>kWh</small>");
        setHTML("e-day-cost", fmtMoney(p.dayCost, p.currency));
        setHTML("e-month-kwh", fmtNum(p.monthKwh, 3) + " <small>kWh</small>");
        setHTML("e-month-cost", fmtMoney(p.monthCost, p.currency));
        setHTML("e-proj-day", fmtNum(p.projectedDayKwh, 2) + " <small>kWh</small>");
        setHTML("e-proj-day-cost", fmtMoney(p.projectedDayCost, p.currency));
        setHTML("e-proj-month", fmtNum(p.projectedMonthKwh, 2) + " <small>kWh</small>");
        setHTML("e-proj-month-cost", fmtMoney(p.projectedMonthCost, p.currency));
        var since = p.trackedSince ? new Date(p.trackedSince).toLocaleString() : "-";
        setText("e-note", "ค่าประมาณจาก CPU load (ไม่ใช่มิเตอร์วัดไฟ) เริ่มสะสมตั้งแต่ " + since + " และต่อเนื่องหลังรีสตาร์ท");
        renderEnergyCost(p);
      })
      .catch(function () {});
  }

  /**
   * Daily electricity-cost bar/line chart in the configured currency. The
   * backend already returns per-day kWh in p.history; the cost is kWh x unit
   * price. Older days simply have no bar until the meter has run that long.
   */
  function renderEnergyCost(p) {
    var canvas = $("c-energy-cost");
    if (!canvas) return;
    var price = p.pricePerKwh || 0;
    var cur = p.currency || "บาท";
    var unitEl = $("e-cost-unit");
    if (unitEl) unitEl.textContent = cur;
    var hist = p.history || [];
    var labels = [], costs = [], total = 0, days = 0;
    for (var i = 0; i < hist.length; i++) {
      var row = hist[i];
      if (!row || row.day == null) continue;
      var t = Date.parse(row.day + "T00:00:00");
      if (isNaN(t)) continue;
      var cost = (row.kwh || 0) * price;
      labels.push(t);
      costs.push(cost);
      total += cost;
      days++;
    }
    setText("e-cost-kpi", days
      ? ("รวม " + fmtMoney(total, cur) + " · เฉลี่ย " + fmtMoney(total / days, cur) + "/วัน · " + days + " วัน")
      : "ยังไม่มีข้อมูลย้อนหลัง");
    drawChart(canvas, labels, [{ name: "ค่าไฟ/วัน (" + cur + ")", color: "#f4c44e", values: costs }],
      { min: 0, empty: "ยังไม่มีข้อมูลย้อนหลัง (จะเริ่มมีหลังผ่านไป 1 วัน)" });
  }

  /* ---------------- history + charts ---------------- */

  function fetchWeather() {
    fetch(withToken("/api/weather?range=" + encodeURIComponent(range)), { cache: "no-store" })
      .then(function (r) { if (!r.ok) throw new Error(String(r.status)); return r.json(); })
      .then(function (d) {
        setText("w-checks", fmtNum(d.checks || 0, 0));
        var lbl = d.current === "THUNDER" ? "ฝนตกหนัก (พายุ)" : (d.current === "RAIN" ? "ฝนตกเบา" : "ไม่ตก");
        setText("w-now", lbl);
        var canvas = $("c-weather");
        if (!canvas) return;
        if (!d.t || !d.t.length) {
          drawChart(canvas, [], [], { empty: "ยังไม่มีประวัติการเช็คฝน" });
          return;
        }
        drawChart(canvas, d.t, [
          { name: "ระดับฝน (0=ไม่ตก, 1=เบา, 2=หนัก)", color: "#59d6d6", values: d.levels }
        ], { min: 0, max: 2.2 });
      })
      .catch(function () {});
  }

  function fetchHistory() {
    fetch(withToken("/api/history?range=" + encodeURIComponent(range)), { cache: "no-store" })
      .then(function (r) { if (!r.ok) throw new Error(String(r.status)); return r.json(); })
      .then(function (d) { historyData = d; drawAll(); })
      .catch(function () { historyData = null; drawAll(); });
  }

  function fetchDistance() {
    fetch(withToken("/api/distance?range=" + encodeURIComponent(distanceRange)), { cache: "no-store" })
      .then(function (r) { if (!r.ok) throw new Error(String(r.status)); return r.json(); })
      .then(function (d) { distanceData = d; drawDistance(); })
      .catch(function () { distanceData = null; drawDistance(); });
  }

  function drawDistance() {
    var canvas = $("c-distance");
    if (!canvas) return;
    var d = distanceData;
    if (!d || !d.t || !d.t.length) {
      drawChart(canvas, [], [], { empty: "ยังไม่มีประวัติ view/sim distance" });
      return;
    }
    drawChart(canvas, d.t, [
      { name: "View distance", color: "#5b8cff", values: d.viewDistance || [] },
      { name: "Simulation distance", color: "#3ddc97", values: d.simulationDistance || [] }
    ], { min: 0, max: 12 });
  }

  function updateExports() {
    var h = $("export-history");
    if (h) {
      h.href = withToken("/api/history.csv?range=" + encodeURIComponent(range));
      h.setAttribute("download", "timesmp-history-" + range + ".csv");
    }
    var dist = $("export-distance");
    if (dist) {
      dist.href = withToken("/api/distance.csv?range=" + encodeURIComponent(distanceRange));
      dist.setAttribute("download", "timesmp-distance-" + distanceRange + ".csv");
    }
    var ph = $("export-players-history");
    if (ph) {
      // Fixed 30-day window: one button, always the full retention history.
      ph.href = withToken("/api/players-history.csv?range=30d");
      ph.setAttribute("download", "timesmp-players-history-30d.csv");
    }
    var ev = $("export-events");
    if (ev) {
      ev.href = withToken("/api/events.csv");
      ev.setAttribute("download", "timesmp-events.csv");
    }
    var pt = $("export-playtime");
    if (pt) {
      pt.href = withToken("/api/playtime.csv");
      pt.setAttribute("download", "timesmp-playtime.csv");
    }
    var en = $("export-energy");
    if (en) {
      en.href = withToken("/api/energy.csv");
      en.setAttribute("download", "timesmp-energy.csv");
    }
    var wt = $("export-weather");
    if (wt) {
      wt.href = withToken("/api/weather.csv");
      wt.setAttribute("download", "timesmp-weather-30d.csv");
    }
    var rs = $("export-resources");
    if (rs) {
      rs.href = withToken("/api/resources-history.csv?range=30d");
      rs.setAttribute("download", "timesmp-resources-history-30d.csv");
    }
    var s = $("export-sales");
    if (s) {
      s.href = withToken("/api/sales.csv?" + salesQuery());
      s.setAttribute("download", "timesmp-sales-" + salesRange + ".csv");
    }
    var w = $("export-warehouse");
    if (w) {
      w.href = withToken("/api/warehouse.csv?" + warehouseQuery());
      w.setAttribute("download", "timesmp-warehouse.csv");
    }
    var ord = $("export-orders");
    if (ord) {
      ord.href = withToken("/api/orders.csv?" + ordersQuery());
      ord.setAttribute("download", "timesmp-orders.csv");
    }
    var inc = $("export-income");
    if (inc) {
      inc.href = withToken("/api/income.csv?range=" + encodeURIComponent(incomeRange));
      inc.setAttribute("download", "timesmp-income-" + incomeRange + ".csv");
    }
    var fees = $("export-fees");
    if (fees) {
      fees.href = withToken("/api/fees.csv?range=" + encodeURIComponent(feeRange));
      fees.setAttribute("download", "timesmp-fees-" + feeRange + ".csv");
    }
    var ld = $("export-ledger");
    if (ld) {
      ld.href = withToken("/api/ledger.csv?" + ledgerQuery());
      ld.setAttribute("download", "timesmp-ledger-" + ledgerRange + ".csv");
    }
    var pur = $("export-purchases");
    if (pur) {
      pur.href = withToken("/api/purchases.csv?" + purchaseQuery());
      pur.setAttribute("download", "timesmp-purchases-" + purchaseRange + ".csv");
    }
    var pfx = $("export-price-history");
    if (pfx) {
      var chartSel = $("sales-chart-item");
      var chartItem = chartSel ? chartSel.value : "";
      pfx.href = withToken("/api/sales/history.csv?item=" + encodeURIComponent(chartItem) +
        "&range=" + encodeURIComponent(chartRange));
      pfx.setAttribute("download", "timesmp-price-history-" + chartRange + ".csv");
    }
  }

  /* ---------------- sales ---------------- */

  function salesQuery() {
    var q = "range=" + encodeURIComponent(salesRange);
    var player = $("sales-player") ? $("sales-player").value.trim() : "";
    var item = $("sales-item") ? $("sales-item").value.trim() : "";
    if (player) q += "&player=" + encodeURIComponent(player);
    if (item) q += "&item=" + encodeURIComponent(item);
    return q;
  }

  function fmtDateTime(ts) {
    var d = new Date(ts);
    if (isNaN(d.getTime())) return "-";
    return d.toLocaleDateString([], { day: "2-digit", month: "2-digit" }) + " " + fmtTime(ts);
  }

  function fetchSales() {
    fetch(withToken("/api/sales?" + salesQuery()), { cache: "no-store" })
      .then(function (r) { if (!r.ok) throw new Error(String(r.status)); return r.json(); })
      .then(renderSales)
      .catch(function () {
        setHTML("sales-body", '<tr><td colspan="7" class="muted-cell">โหลดประวัติการขายไม่ได้</td></tr>');
      });
    fetch(withToken("/api/sales/items?" + salesQuery()), { cache: "no-store" })
      .then(function (r) { if (!r.ok) throw new Error(String(r.status)); return r.json(); })
      .then(function (d) { renderSalesItems(d); populateChartItems(d.items || []); fetchSalesChart(); })
      .catch(function () {
        setHTML("sales-items-body", '<tr><td colspan="4" class="muted-cell">โหลดประวัติการขายไม่ได้</td></tr>');
      });
  }

  function renderSales(d) {
    var cur = d.currency || "";
    var sum = d.summary || {};
    setText("s-tx", sum.transactions == null ? "-" : sum.transactions);
    setText("s-tx-sub", d.matched != null && d.matched > (d.returned || 0)
      ? "แสดง " + d.returned + " จาก " + d.matched : ("ช่วง " + (d.range || salesRange)));
    setText("s-items", sum.items == null ? "-" : sum.items);
    setText("s-items-sub", "ชิ้น");
    setText("s-coins", fmtMoney(sum.coinsPaid, cur));
    setText("s-coins-sub", "จ่ายให้ผู้เล่น");
    setText("s-avg", fmtMoney(sum.avgUnitPrice, cur));
    setText("s-avg-sub", "ต่อ 1 ชิ้น");

    var rows = d.sales || [];
    setHTML("sales-body", rows.length ? rows.map(function (r) {
      return '<tr>' +
        '<td class="muted-cell">' + esc(fmtDateTime(r.t)) + '</td>' +
        '<td>' + esc(r.player) + '</td>' +
        '<td class="item" title="' + esc(r.itemId) + '">' + esc(shortName(r.label || r.itemId)) + '</td>' +
        '<td class="num">' + esc(r.count) + '</td>' +
        '<td class="num">' + esc(fmtNum(r.unitPrice, 2)) + '</td>' +
        '<td class="num">' + esc(fmtNum(r.earned, 2)) + '</td>' +
        '<td class="muted-cell">' + esc(r.source) + '</td>' +
        '</tr>';
    }).join("") : '<tr><td colspan="7" class="muted-cell">ไม่มีรายการขายในช่วงนี้</td></tr>');
  }

  function renderSalesItems(d) {
    var rows = d.items || [];
    setHTML("sales-items-body", rows.length ? rows.slice(0, 60).map(function (it) {
      return '<tr data-item="' + esc(it.itemId) + '">' +
        '<td class="item" title="' + esc(it.itemId) + '">' + esc(shortName(it.label || it.itemId)) + '</td>' +
        '<td class="num">' + esc(it.count == null ? "-" : it.count) + '</td>' +
        '<td class="num">' + esc(it.transactions == null ? "-" : it.transactions) + '</td>' +
        '<td class="num">' + esc(fmtNum(it.earned, 2)) + '</td>' +
        '</tr>';
    }).join("") : '<tr><td colspan="4" class="muted-cell">ยังไม่มีข้อมูล</td></tr>');
  }

  /* ---------------- purchases ---------------- */

  var purchaseRange = "24h";

  function purchaseQuery() {
    var q = "range=" + encodeURIComponent(purchaseRange);
    var player = $("purchase-player") ? $("purchase-player").value.trim() : "";
    var item = $("purchase-item") ? $("purchase-item").value.trim() : "";
    if (player) q += "&player=" + encodeURIComponent(player);
    if (item) q += "&item=" + encodeURIComponent(item);
    return q;
  }

  function fetchPurchases() {
    fetch(withToken("/api/purchases?" + purchaseQuery()), { cache: "no-store" })
      .then(function (r) { if (!r.ok) throw new Error(String(r.status)); return r.json(); })
      .then(renderPurchases)
      .catch(function () {
        setHTML("purchase-body", '<tr><td colspan="8" class="muted-cell">โหลดประวัติการซื้อไม่ได้</td></tr>');
      });
    fetch(withToken("/api/purchases/items?" + purchaseQuery()), { cache: "no-store" })
      .then(function (r) { if (!r.ok) throw new Error(String(r.status)); return r.json(); })
      .then(renderPurchaseItems)
      .catch(function () {
        setHTML("purchase-items-body", '<tr><td colspan="4" class="muted-cell">โหลดประวัติการซื้อไม่ได้</td></tr>');
      });
  }

  function renderPurchases(d) {
    var cur = d.currency || "";
    var sum = d.summary || {};
    setText("p-tx", sum.transactions == null ? "-" : sum.transactions);
    setText("p-tx-sub", d.matched != null && d.matched > (d.returned || 0)
      ? "แสดง " + d.returned + " จาก " + d.matched : ("ช่วง " + (d.range || purchaseRange)));
    setText("p-items", sum.items == null ? "-" : sum.items);
    setText("p-spent", fmtMoney(sum.coinsSpent, cur));
    setText("p-avg", fmtMoney(sum.avgUnitPrice, cur));

    var rows = d.purchases || [];
    setHTML("purchase-body", rows.length ? rows.map(function (r) {
      return '<tr>' +
        '<td class="muted-cell">' + esc(fmtDateTime(r.t)) + '</td>' +
        '<td>' + esc(r.buyer) + '</td>' +
        '<td class="muted-cell">' + esc(r.seller || "server") + '</td>' +
        '<td class="item" title="' + esc(r.itemId) + '">' + esc(shortName(r.label || r.itemId)) + '</td>' +
        '<td class="num">' + esc(r.count) + '</td>' +
        '<td class="num">' + esc(fmtNum(r.unitPrice, 2)) + '</td>' +
        '<td class="num">' + esc(fmtNum(r.spent, 2)) + '</td>' +
        '<td class="muted-cell">' + esc(r.source) + '</td>' +
        '</tr>';
    }).join("") : '<tr><td colspan="8" class="muted-cell">ไม่มีรายการซื้อในช่วงนี้</td></tr>');

    var buyers = d.topBuyers || [];
    setHTML("purchase-buyers-body", buyers.length ? buyers.map(function (b) {
      return '<tr><td>' + esc(b.player) + '</td>' +
        '<td class="num">' + esc(b.count == null ? "-" : b.count) + '</td>' +
        '<td class="num">' + esc(fmtNum(b.spent, 2)) + '</td></tr>';
    }).join("") : '<tr><td colspan="3" class="muted-cell">ยังไม่มีข้อมูล</td></tr>');
  }

  function renderPurchaseItems(d) {
    var rows = d.items || [];
    setHTML("purchase-items-body", rows.length ? rows.slice(0, 60).map(function (it) {
      return '<tr data-item="' + esc(it.itemId) + '">' +
        '<td class="item" title="' + esc(it.itemId) + '">' + esc(shortName(it.label || it.itemId)) + '</td>' +
        '<td class="num">' + esc(it.count == null ? "-" : it.count) + '</td>' +
        '<td class="num">' + esc(it.transactions == null ? "-" : it.transactions) + '</td>' +
        '<td class="num">' + esc(fmtNum(it.spent, 2)) + '</td>' +
        '</tr>';
    }).join("") : '<tr><td colspan="4" class="muted-cell">ยังไม่มีข้อมูล</td></tr>');
  }

  /* ---------------- price / volume / multiplier charts ---------------- */

  function populateChartItems(items) {
    var sel = $("sales-chart-item");
    if (!sel) return;
    var sig = items.map(function (it) { return it.itemId; }).join("|");
    if (sig === chartItemsSig) return;
    chartItemsSig = sig;
    var prev = sel.value;
    sel.innerHTML = items.map(function (it) {
      return '<option value="' + esc(it.itemId) + '">' + esc(shortName(it.label || it.itemId)) + '</option>';
    }).join("");
    if (prev && items.some(function (it) { return it.itemId === prev; })) sel.value = prev;
  }

  function fetchSalesChart() {
    var sel = $("sales-chart-item");
    var item = sel ? sel.value : "";
    if (!item) { salesChartData = null; drawSalesCharts(); return; }
    var q = "item=" + encodeURIComponent(item) + "&range=" + encodeURIComponent(chartRange);
    fetch(withToken("/api/sales/history?" + q), { cache: "no-store" })
      .then(function (r) { if (!r.ok) throw new Error(String(r.status)); return r.json(); })
      .then(function (d) { salesChartData = d; drawSalesCharts(); })
      .catch(function () { salesChartData = null; drawSalesCharts(); });
  }

  function hasSeriesData(values) {
    return !!values && values.some(function (v) { return v != null && !isNaN(v); });
  }

  function drawSalesCharts() {
    var d = salesChartData;
    var priceCanvas = $("c-price"), shopCanvas = $("c-shop");
    var volumeCanvas = $("c-volume"), multCanvas = $("c-mult");
    if (!priceCanvas || !shopCanvas || !volumeCanvas || !multCanvas) return;
    if (!d || !d.t || !d.t.length) {
      drawChart(priceCanvas, [], [], { empty: "ยังไม่มีข้อมูลราคาสำหรับไอเท็มนี้" });
      if (d && d.liveShopPrice > 0) {
        var nowMs = Date.now();
        drawChart(shopCanvas, [nowMs - 3600000, nowMs], [
          { name: "ร้านคลัง (คำนวณสด)", color: "#ff8a5b", values: [d.liveShopPrice, d.liveShopPrice] }
        ], { bridge: true, legendLast: true, unit: d.currency || "", min: 0 });
      } else {
        drawChart(shopCanvas, [], [], { empty: "ยังไม่มีข้อมูลราคาร้านคลังสำหรับไอเท็มนี้" });
      }
      drawChart(volumeCanvas, [], [], { empty: "ยังไม่มีข้อมูลการขาย" });
      drawChart(multCanvas, [], [], { empty: "ยังไม่มีข้อมูลตัวคูณราคา" });
      return;
    }
    // Only plot series that actually have numbers; many items are not
    // dynamically priced, so the multiplier/adjusted-price lines are empty.
    var currency = d.currency || "";
    var priceSeries = [];
    if (hasSeriesData(d.price)) {
      var baseVals = d.price.map(function (p, idx) {
        if (p == null || isNaN(p)) return null;
        var m = d.multiplier && d.multiplier[idx];
        return (m != null && m > 0) ? Math.round((p / m) * 100) / 100 : p;
      });
      priceSeries.push({ name: "ราคาปกติ", color: "#8e93a4", values: baseVals });
      priceSeries.push({ name: "รับซื้อ", color: "#ff7a2f", values: d.price });
    } else if (hasSeriesData(d.unitPrice)) {
      priceSeries.push({ name: "ขายได้จริง", color: "#ff7a2f", values: d.unitPrice });
    }
    drawChart(priceCanvas, d.t, priceSeries, {
      bridge: true, legendLast: true, unit: currency,
      empty: "ยังไม่มีข้อมูลราคา"
    });
    // The warehouse price is roughly 5x and has its own surge, so it gets a
    // separate chart; mixing it with the normal prices flattened those lines.
    if (hasSeriesData(d.shop)) {
      drawChart(shopCanvas, d.t, [
        { name: "ร้านคลัง", color: "#ff8a5b", values: d.shop }
      ], { bridge: true, legendLast: true, unit: currency, min: 0 });
    } else if (d.liveShopPrice > 0) {
      var liveVals = d.t.map(function () { return d.liveShopPrice; });
      drawChart(shopCanvas, d.t, [
        { name: "ร้านคลัง (คำนวณสด)", color: "#ff8a5b", values: liveVals }
      ], { bridge: true, legendLast: true, unit: currency, min: 0 });
    } else {
      drawChart(shopCanvas, d.t, [], { empty: "ยังไม่มีข้อมูลราคาร้านคลังสำหรับไอเท็มนี้" });
    }
    drawChart(volumeCanvas, d.t, [
      { name: "ชิ้นที่ขาย", color: "#5b8cff", values: d.count }
    ], { min: 0, unit: "ชิ้น", empty: "ยังไม่มีข้อมูลการขาย" });
    // Show the multiplier as a percentage of the normal price (100 = full
    // price, 20 = the 20% floor), which reads better than 0.2..1.0.
    var multPct = (d.multiplier || []).map(function (v) {
      return v == null || isNaN(v) ? null : Math.round(v * 1000) / 10;
    });
    if (hasSeriesData(multPct)) {
      drawChart(multCanvas, d.t, [
        { name: "ตัวคูณ", color: "#b98cff", suffix: "%", values: multPct }
      ], { bridge: true, min: 0, max: 120, legendLast: true });
    } else {
      // Items without dynamic pricing are never reduced, so draw a flat 100%.
      var flat = (d.t || []).map(function () { return 100; });
      drawChart(multCanvas, d.t, [
        { name: "ตัวคูณ (ไม่ลด)", color: "#b98cff", suffix: "%", values: flat }
      ], { min: 0, max: 120 });
    }
  }

  function warehouseQuery() {
    var item = $("warehouse-item") ? $("warehouse-item").value.trim() : "";
    return item ? "item=" + encodeURIComponent(item) : "";
  }

  function fetchWarehouse() {
    fetch(withToken("/api/warehouse?" + warehouseQuery()), { cache: "no-store" })
      .then(function (r) { if (!r.ok) throw new Error(String(r.status)); return r.json(); })
      .then(renderWarehouse)
      .catch(function () {
        setHTML("warehouse-body", '<tr><td colspan="7" class="muted-cell">โหลดคลังไม่ได้</td></tr>');
      });
  }

  function renderWarehouse(d) {
    setText("w-total", d.totalItems == null ? "-" : d.totalItems);
    setText("w-total-sub", "ชิ้น");
    setText("w-distinct", d.distinctItems == null ? "-" : d.distinctItems);
    setText("w-rows", d.rows == null ? "-" : d.rows);
    setText("w-rows-sub", "แถว");
    setText("w-shards", d.shards == null ? "-" : d.shards);
    var rows = d.items || [];
    setHTML("warehouse-body", rows.length ? rows.map(function (r) {
      return '<tr>' +
        '<td class="item" title="' + esc(r.itemId) + '">' + esc(shortName(r.label || r.itemId)) + '</td>' +
        '<td class="num">' + esc(r.count) + '</td>' +
        '<td class="muted-cell">' + (r.variant ? "NBT" : "ปกติ") + '</td>' +
        '<td class="num">' + esc(fmtMoney(r.shopPrice || 0, d.currency)) + '</td>' +
        '<td class="muted-cell">' + esc(r.source || "-") + '</td>' +
        '<td class="muted-cell">' + esc(r.fromName || "-") + '</td>' +
        '<td class="muted-cell">' + esc(r.lastT ? fmtDateTime(r.lastT) : "-") + '</td>' +
        '</tr>';
    }).join("") : '<tr><td colspan="7" class="muted-cell">ยังไม่มีของในคลัง</td></tr>');
  }

  /* ---------------- orders ---------------- */

  function ordersQuery() {
    var parts = [];
    var player = $("orders-player") ? $("orders-player").value.trim() : "";
    var status = $("orders-status") ? $("orders-status").value : "";
    var range = $("orders-range") ? $("orders-range").value : "";
    if (player) parts.push("player=" + encodeURIComponent(player));
    if (status) parts.push("status=" + encodeURIComponent(status));
    if (range) parts.push("range=" + encodeURIComponent(range));
    return parts.join("&");
  }

  function fetchOrders() {
    fetch(withToken("/api/orders?" + ordersQuery()), { cache: "no-store" })
      .then(function (r) { if (!r.ok) throw new Error(String(r.status)); return r.json(); })
      .then(renderOrders)
      .catch(function () {
        setHTML("orders-body", '<tr><td colspan="9" class="muted-cell">โหลดกระดานออเดอร์ไม่ได้</td></tr>');
      });
  }

  function renderOrders(d) {
    var counts = d.counts || {};
    setText("o-total", d.total == null ? "-" : d.total);
    setText("o-total-sub", "ใบ");
    setText("o-open", counts.OPEN == null ? "-" : counts.OPEN);
    setText("o-filled", counts.FILLED == null ? "-" : counts.FILLED);
    var closed = (counts.CANCELLED || 0) + (counts.EXPIRED || 0);
    setText("o-closed", closed);
    var rows = d.orders || [];
    setHTML("orders-body", rows.length ? rows.map(function (o) {
      return '<tr>' +
        '<td class="muted-cell" title="' + esc(o.id) + '">' + esc(o.id) + '</td>' +
        '<td class="item" title="' + esc(o.itemId) + '">' + esc(shortName(o.item || o.itemId)) + '</td>' +
        '<td class="num">' + esc(o.count) + '</td>' +
        '<td class="num">' + esc(fmtMoney(o.price, d.currency)) + '</td>' +
        '<td class="num">' + esc(fmtMoney(o.total, d.currency)) + '</td>' +
        '<td>' + esc(o.buyer || "-") + '</td>' +
        '<td class="muted-cell">' + esc(o.filler || "-") + '</td>' +
        '<td class="muted-cell">' + esc(o.status || "-") + '</td>' +
        '<td class="muted-cell">' + esc((o.delivered || 0) + "/" + (o.count || 0)) + '</td>' +
        '</tr>';
    }).join("") : '<tr><td colspan="9" class="muted-cell">ยังไม่มีออเดอร์</td></tr>');
  }

  /* ---------------- modrinth mod updates ---------------- */

  var modsPoll = null;

  function fetchMods(force) {
    var url = withToken("/api/mods/updates" + (force ? "?refresh=1" : ""));
    fetch(url, { cache: "no-store" })
      .then(function (r) { if (!r.ok) throw new Error(String(r.status)); return r.json(); })
      .then(renderMods)
      .catch(function () {
        setHTML("mods-body", '<tr><td colspan="5" class="muted-cell">โหลดข้อมูลอัปเดตไม่ได้</td></tr>');
      });
  }

  function renderMods(d) {
    setText("mods-total", d.total == null ? "-" : d.total);
    setText("mods-found", d.found == null ? "-" : d.found);
    setText("mods-updates", d.updates == null ? "-" : d.updates);
    setText("mods-checked", d.checkedAt ? fmtDateTime(d.checkedAt) : "ยังไม่เคย");
    setText("mods-interval", "ทุก " + (d.intervalHours || 6) + " ชม." + (d.autoCheck === false ? " (ปิดอัตโนมัติ)" : ""));
    setText("mods-filter", (d.loader || "fabric") + " / " + (d.gameVersion || ""));
    var updateBtn = $("mods-update");
    if (d.updateEnabled === false) {
      if (updateBtn) { updateBtn.disabled = true; updateBtn.title = "ปิดใน config"; }
      setText("mods-update-src", "ปิดปุ่มอัปเดต (statusModUpdateEnabled=false)");
    } else if (updateBtn) {
      updateBtn.disabled = false;
      updateBtn.title = "";
      setText("mods-update-src", d.updateUrl ? "ต้นทาง: " + d.updateUrl : "-");
    }
    var meta = "ตรวจล่าสุด: " + (d.checkedAt ? fmtDateTime(d.checkedAt) : "ยังไม่เคย");
    if (d.refreshing) meta = "กำลังตรวจสอบกับ Modrinth...";
    else if (d.error) meta = d.error;
    setText("mods-meta", meta);
    renderBundled(d.bundled);
    if (d.enabled === false) {
      setHTML("mods-body", '<tr><td colspan="5" class="muted-cell">ปิดอยู่ (statusModrinthEnabled=false)</td></tr>');
      return;
    }
    var rows = d.mods || [];
    if (!rows.length) {
      setHTML("mods-body", '<tr><td colspan="5" class="muted-cell">' + (d.refreshing ? "กำลังตรวจสอบ..." : "ยังไม่มีข้อมูล") + '</td></tr>');
    } else {
      setHTML("mods-body", rows.map(function (m) {
        var state, cls;
        if (!m.found) { state = "ไม่พบบน Modrinth"; cls = "muted-cell"; }
        else if (m.updateAvailable) { state = "มีอัปเดต"; cls = "mod-update"; }
        else { state = "ล่าสุดแล้ว"; cls = "mod-ok"; }
        var name = m.pageUrl
          ? '<a href="' + esc(m.pageUrl) + '" target="_blank" rel="noreferrer noopener">' + esc(m.title || m.file) + '</a>'
          : esc(m.title || m.file);
        var latest = m.found ? esc(m.latestVersion || "-") : "-";
        if (m.updateAvailable && m.latestVersion) latest = '<b>' + esc(m.latestVersion) + '</b>';
        return '<tr>' +
          '<td class="item">' + name + '</td>' +
          '<td class="muted-cell" title="' + esc(m.file) + '">' + esc(m.file) + '</td>' +
          '<td class="muted-cell">' + esc(m.found ? (m.currentVersion || "-") : "-") + '</td>' +
          '<td class="muted-cell">' + latest + '</td>' +
          '<td class="' + cls + '">' + esc(state) + '</td>' +
          '</tr>';
      }).join(""));
    }
    if (d.refreshing) {
      if (!modsPoll) modsPoll = setInterval(function () { fetchMods(false); }, 3000);
    } else if (modsPoll) {
      clearInterval(modsPoll); modsPoll = null;
    }
  }

  function renderBundled(b) {
    var body = $("bundled-body");
    if (!body) return;
    var build = (b && b.build && b.build.builtFor) || {};
    var head = b && b.build
      ? "สร้างสําหรับ Minecraft " + (build.minecraft || "-")
        + " &middot; loader " + (build.fabricLoader || "-")
        + " &middot; Fabric API " + (build.fabricApi || "-")
        + " &middot; ฝัง " + (b.count || 0) + " ม็อด"
      : "ไม่พบข้อมูล build ใน jar นี้";
    setHTML("bundled-build", head);
    var rows = (b && b.mods) || [];
    if (!rows.length) {
      setHTML("bundled-body", '<tr><td colspan="4" class="muted-cell">ไม่มีข้อมูล</td></tr>');
      return;
    }
    setHTML("bundled-body", rows.map(function (m) {
      var kb = m.bytes ? Math.round(m.bytes / 1024) + " KB" : "-";
      return '<tr>' +
        '<td class="item">' + esc(m.id || "-") + '</td>' +
        '<td class="muted-cell">' + esc(m.version || "-") + '</td>' +
        '<td class="muted-cell">' + esc(m.file || "-") + '</td>' +
        '<td class="muted-cell">' + esc(kb) + '</td>' +
        '</tr>';
    }).join(""));
  }

  /* ---------------- mod update ---------------- */
  function setMsg(id, text, kind) {
    var el = $(id);
    if (!el) return;
    el.textContent = text || "";
    el.className = "admin-msg" + (kind ? " " + kind : "");
  }

  function adminPost(path, body) {
    return fetch(path, {
      method: "POST", cache: "no-store",
      headers: { "Content-Type": "application/json", "X-Requested-With": "timesmp" },
      body: JSON.stringify(body)
    }).then(function (r) {
      return r.json().catch(function () { return {}; }).then(function (d) {
        return { status: r.status, body: d };
      });
    });
  }

  function adminError(d) {
    if (d.status === 403) return "ถูกปฏิเสธ (CSRF/origin)";
    if (d.status === 415) return "รูปแบบ request ไม่ถูกต้อง";
    if (d.status === 429) return "เรียกถี่เกินไป กรุณารอสักครู่";
    if (d.status === 413) return "ข้อมูลใหญ่เกินไป";
    return (d.body && d.body.message) || ("ผิดพลาด HTTP " + d.status);
  }

  function doModUpdate() {
    if (!window.confirm("อัปเดต timesmp.jar?\n\n"
      + "- ดาวน์โหลดไฟล์ใหม่และแทนที่ mods/timesmp.jar (สํารองไฟล์เดิม)\n"
      + "- เซิร์ฟเวอร์ไม่ปิด ผู้เล่นไม่หลุด\n"
      + "- ม็อดใหม่มีผลเมื่อรีสตาร์ทเซิร์ฟเวอร์ครั้งถัดไป")) return;
    var btn = $("mods-update");
    var oldLabel = btn ? btn.textContent : "";
    if (btn) { btn.disabled = true; btn.textContent = "กําลังอัปเดต..."; }
    setMsg("mods-update-msg", "กําลังดาวน์โหลดและตรวจสอบไฟล์...", "");
    adminPost("/api/mods/update", { confirm: "update" }).then(function (d) {
      if (d.status === 200 && d.body && d.body.ok) {
        var kb = Math.round((d.body.bytes || 0) / 1024);
        setMsg("mods-update-msg", (d.body.message || "อัปเดตแล้ว") + " (ไฟล์ " + kb + " KB)", "ok");
      } else {
        setMsg("mods-update-msg", adminError(d) + (d.body && d.body.message ? " — " + d.body.message : ""), "err");
      }
      if (btn) { btn.disabled = false; btn.textContent = oldLabel; }
    }).catch(function () {
      setMsg("mods-update-msg", "เชื่อมต่อไม่สําเร็จ", "err");
      if (btn) { btn.disabled = false; btn.textContent = oldLabel; }
    });
  }

  /* ---------------- income ---------------- */

  function fetchIncome() {
    fetch(withToken("/api/income?range=" + encodeURIComponent(incomeRange)), { cache: "no-store" })
      .then(function (r) { if (!r.ok) throw new Error(String(r.status)); return r.json(); })
      .then(renderIncome)
      .catch(function () {
        setHTML("income-groups", '<tr><td colspan="5" class="muted-cell">โหลดรายได้ไม่ได้</td></tr>');
        drawChart($("c-income"), [], [], { empty: "โหลดรายได้ไม่ได้" });
      });
  }

  function renderIncome(d) {
    var cur = d.currency || "";
    var s = d.summary || {};
    setText("inc-inflow", fmtMoney(s.inflow, cur));
    setText("inc-outflow", fmtMoney(s.outflow, cur));
    setText("inc-net", fmtMoney(s.net, cur));
    setText("inc-systemnet", fmtMoney(d.systemNet, cur));
    var groups = d.groups || [];
    setHTML("income-groups", groups.length ? groups.map(function (g) {
      return '<tr>' +
        '<td>' + esc(g.label) + '</td>' +
        '<td class="num">' + esc(fmtMoney(g.inflow, cur)) + '</td>' +
        '<td class="num">' + esc(fmtMoney(g.outflow, cur)) + '</td>' +
        '<td class="num">' + esc(fmtMoney(g.net, cur)) + '</td>' +
        '<td class="num">' + esc(g.count) + '</td>' +
        '</tr>';
    }).join("") : '<tr><td colspan="5" class="muted-cell">ยังไม่มีข้อมูลในช่วงนี้</td></tr>');
    drawIncomeChart(d);
  }

  function drawIncomeChart(d) {
    var canvas = $("c-income");
    if (!canvas) return;
    if (!d || !d.t || !d.t.length) {
      drawChart(canvas, [], [], { empty: "ยังไม่มีข้อมูลรายได้" });
      return;
    }
    drawChart(canvas, d.t, [
      { name: "รายรับ", color: "#3ddc97", values: d.inflow },
      { name: "รายจ่าย", color: "#ef6b6b", values: d.outflow },
      { name: "สุทธิ", color: "#5b8cff", values: d.net }
    ], {});
  }

  /* ---------------- player balance chart & ledger ---------------- */

  function ledgerQuery() {
    var p = new URLSearchParams();
    p.set("range", ledgerRange);
    var sel = $("ledger-player");
    if (sel && sel.value) p.set("player", sel.value);
    var typ = $("ledger-type");
    if (typ && typ.value) p.set("type", typ.value);
    return p.toString();
  }

  function fetchLedger() {
    fetch(withToken("/api/ledger?" + ledgerQuery()), { cache: "no-store" })
      .then(function (r) { if (!r.ok) throw new Error(String(r.status)); return r.json(); })
      .then(renderLedger)
      .catch(function () {
        setHTML("ledger-body", '<tr><td colspan="8" class="muted-cell">โหลดสมุดบัญชีไม่ได้</td></tr>');
        drawChart($("c-balance"), [], [], { empty: "โหลดกราฟยอดเงินไม่ได้" });
      });
  }

  function renderLedger(d) {
    ledgerData = d;
    var cur = d.currency || "";
    var s = d.summary || {};
    setText("ld-bal", fmtMoney(s.currentBalance, cur));
    setText("ld-bal-sub", d.selectedName || "ผู้เล่นทั้งหมด");
    setText("ld-in", "+" + fmtMoney(s.inflow, cur));
    setText("ld-out", "-" + fmtMoney(s.outflow, cur));
    var netVal = Number(s.net || 0);
    var netEl = $("ld-net");
    if (netEl) {
      netEl.textContent = (netVal >= 0 ? "+" : "") + fmtMoney(netVal, cur);
      netEl.style.color = netVal > 0 ? "#3ddc97" : (netVal < 0 ? "#ef6b6b" : "");
    }
    setText("ld-tx", fmtNum(s.transactions || 0, 0) + " รายการ");
    setText("ld-chart-title", d.selectedPlayer
      ? ("กราฟยอดเงินคงเหลือของ " + (d.selectedName || ""))
      : "กราฟยอดเงินคงเหลือของผู้เล่นแต่ละคน (เปรียบเทียบ)");

    // Update player selector dropdown while preserving selection
    var players = d.players || [];
    var sig = players.map(function (p) { return p.uuid + ":" + p.balance; }).join("|");
    var sel = $("ledger-player");
    if (sel && sig !== ledgerPlayersSig) {
      var prev = sel.value;
      ledgerPlayersSig = sig;
      sel.innerHTML = '<option value="">ผู้เล่นทั้งหมด (เปรียบเทียบ)</option>' + players.map(function (p) {
        return '<option value="' + esc(p.uuid) + '">' + esc(p.name) + ' — ' + esc(fmtMoney(p.balance, cur)) + '</option>';
      }).join("");
      sel.value = prev;
    }

    // Player balances summary table
    setHTML("ledger-players-body", players.length ? players.map(function (p) {
      var active = d.selectedPlayer && d.selectedPlayer === p.uuid ? ' style="background:rgba(91,140,255,0.14)"' : '';
      var n = Number(p.periodNet || 0);
      var nColor = n > 0 ? '#3ddc97' : (n < 0 ? '#ef6b6b' : '');
      return '<tr data-luuid="' + esc(p.uuid) + '" class="clickable"' + active + '>' +
        '<td><b>' + esc(p.name) + '</b></td>' +
        '<td class="num"><b>' + esc(fmtMoney(p.balance, cur)) + '</b></td>' +
        '<td class="num" style="color:#3ddc97">+' + esc(fmtMoney(p.periodInflow, cur)) + '</td>' +
        '<td class="num" style="color:#ef6b6b">-' + esc(fmtMoney(p.periodOutflow, cur)) + '</td>' +
        '<td class="num" style="color:' + nColor + '">' + (n >= 0 ? '+' : '') + esc(fmtMoney(n, cur)) + '</td>' +
        '<td class="num">' + esc(p.periodTx) + '</td>' +
        '</tr>';
    }).join("") : '<tr><td colspan="6" class="muted-cell">ยังไม่มีข้อมูลผู้เล่น</td></tr>');

    // Ledger rows table
    var rows = d.entries || [];
    setHTML("ledger-body", rows.length ? rows.map(function (r) {
      var isIn = r.type === "in";
      var color = isIn ? "#3ddc97" : "#ef6b6b";
      var sign = isIn ? "+" : "";
      return '<tr>' +
        '<td>' + esc(fmtDateTime(r.t)) + '</td>' +
        '<td><b>' + esc(r.player) + '</b></td>' +
        '<td>' + esc(r.category) + '</td>' +
        '<td>' + esc(r.detail) + '</td>' +
        '<td>' + esc(r.counterparty) + '</td>' +
        '<td class="num" style="color:' + color + ';font-weight:600">' + sign + esc(fmtMoney(r.delta, cur)) + '</td>' +
        '<td class="num muted">' + esc(fmtMoney(r.balanceBefore, cur)) + '</td>' +
        '<td class="num"><b>' + esc(fmtMoney(r.balanceAfter, cur)) + '</b></td>' +
        '</tr>';
    }).join("") : '<tr><td colspan="8" class="muted-cell">ยังไม่มีรายการในช่วงเวลานี้</td></tr>');

    drawBalanceChart(d);
  }

  function drawBalanceChart(d) {
    var canvas = $("c-balance");
    if (!canvas) return;
    var ch = d && d.chart;
    if (!ch || !ch.t || !ch.t.length || !ch.series || !ch.series.length) {
      drawChart(canvas, [], [], { empty: "ยังไม่มีข้อมูลยอดเงินในช่วงนี้" });
      return;
    }
    var series = ch.series.map(function (s, i) {
      return {
        name: s.name,
        color: PALETTE[i % PALETTE.length],
        values: s.values
      };
    });
    drawChart(canvas, ch.t, series, {});
  }

  /* ---------------- fees ---------------- */

  function fetchFees() {
    fetch(withToken("/api/fees?range=" + encodeURIComponent(feeRange)), { cache: "no-store" })
      .then(function (r) { if (!r.ok) throw new Error(String(r.status)); return r.json(); })
      .then(renderFees)
      .catch(function () {
        setHTML("fees-body", '<tr><td colspan="5" class="muted-cell">โหลดค่าธรรมเนียมไม่ได้</td></tr>');
        setHTML("fees-breakdown-body", '<tr><td colspan="5" class="muted-cell">โหลดค่าธรรมเนียมไม่ได้</td></tr>');
        setHTML("fees-recent-body", '<tr><td colspan="7" class="muted-cell">โหลดค่าธรรมเนียมไม่ได้</td></tr>');
        drawChart($("c-fees"), [], [], { empty: "โหลดค่าธรรมเนียมไม่ได้" });
      });
  }

  function renderFees(d) {
    var cur = d.currency || "";
    var sources = d.sources || [];
    var total = d.total || 0;
    var count = d.transactions || 0;
    setText("f-total", fmtMoney(total, cur));
    setText("f-count", String(count));
    setText("f-avg", count > 0 ? fmtMoney(total / count, cur) : fmtMoney(0, cur));
    var top = null;
    sources.forEach(function (s) { if (!top || (s.amount || 0) > (top.amount || 0)) top = s; });
    if (top && (top.amount || 0) > 0) {
      setText("f-top", top.label || top.key);
      setText("f-top-sub", fmtMoney(top.amount, cur) + " • " + (top.share || 0) + "%");
    } else {
      setText("f-top", "-");
      setText("f-top-sub", "ยังไม่มีค่าธรรมเนียมในช่วงนี้");
    }
    setHTML("fees-body", sources.length ? sources.map(function (s) {
      var pct = s.percent > 0 ? (s.percent + "%") : "-";
      return '<tr>' +
        '<td>' + esc(s.label || s.key) + '</td>' +
        '<td class="num">' + esc(pct) + '</td>' +
        '<td class="num">' + esc(fmtMoney(s.amount || 0, cur)) + '</td>' +
        '<td class="num">' + esc(s.count || 0) + '</td>' +
        '<td class="num">' + esc((s.share || 0) + "%") + '</td>' +
        '</tr>';
    }).join("") : '<tr><td colspan="5" class="muted-cell">ยังไม่มีข้อมูลในช่วงนี้</td></tr>');

    var breakdown = d.breakdown || [];
    setHTML("fees-breakdown-body", breakdown.length ? breakdown.map(function (b) {
      var item = esc(b.item || b.itemId || "ไม่ทราบรายการ");
      if (b.items) item += ' <span class="muted">×' + esc(b.items) + '</span>';
      return '<tr>' +
        '<td>' + esc(b.label || b.source || "-") + '</td>' +
        '<td>' + item + '</td>' +
        '<td class="num">' + esc(fmtMoney(b.saleAmount || 0, cur)) + '</td>' +
        '<td class="num">' + esc(fmtMoney(b.fee || 0, cur)) + '</td>' +
        '<td class="num">' + esc(b.count || 0) + '</td>' +
        '</tr>';
    }).join("") : '<tr><td colspan="5" class="muted-cell">ยังไม่มีข้อมูลในช่วงนี้</td></tr>');

    var recent = d.recent || [];
    setHTML("fees-recent-body", recent.length ? recent.map(function (r) {
      var item = esc(r.item || "-");
      if (r.item && r.count) item += ' <span class="muted">×' + esc(r.count) + '</span>';
      var party = (r.buyer || r.seller)
        ? esc(r.buyer || "?") + ' <span class="muted">→</span> ' + esc(r.seller || "?")
        : '<span class="muted">-</span>';
      return '<tr>' +
        '<td class="muted-cell">' + esc(fmtDateTime(r.t)) + '</td>' +
        '<td>' + esc(r.label || r.source || "-") + '</td>' +
        '<td>' + item + '</td>' +
        '<td>' + party + '</td>' +
        '<td class="num">' + esc(r.saleAmount != null ? fmtMoney(r.saleAmount, cur) : "-") + '</td>' +
        '<td class="num">' + esc(fmtMoney(r.amount || 0, cur)) + '</td>' +
        '<td class="muted-cell">' + esc(r.ref || "-") + '</td>' +
        '</tr>';
    }).join("") : '<tr><td colspan="7" class="muted-cell">ยังไม่มีข้อมูลในช่วงนี้</td></tr>');

    drawFeesChart(d);
  }

  function drawFeesChart(d) {
    var canvas = $("c-fees");
    if (!canvas) return;
    if (!d || !d.t || !d.t.length) {
      drawChart(canvas, [], [], { empty: "ยังไม่มีค่าธรรมเนียมในช่วงนี้" });
      return;
    }
    drawChart(canvas, d.t, [
      { name: "ค่าธรรมเนียม", color: "#f4c44e", values: d.amount }
    ], {});
  }

  var PALETTE = ["#f4c44e", "#3ddc97", "#b98cff", "#5b8cff", "#ef6b6b", "#59d6d6", "#f29d4e"];

  function drawAll() {
    drawCharts();
    drawSparks();
    drawDistance();
    drawSalesCharts();
    if (ledgerData) drawBalanceChart(ledgerData);
    if (powerData) renderEnergyCost(powerData);
  }

  function drawCharts() {
    var d = historyData;
    var ids = ["c-tps", "c-mspt", "c-cpu", "c-syscpu", "c-mem", "c-power", "c-worlds"];
    if (!d || !d.server || !d.server.ts || !d.server.ts.length) {
      ids.forEach(function (id) { drawChart($(id), [], [], { empty: "No history yet" }); });
      return;
    }
    var ts = d.server.ts;
    var s = d.server;
    drawChart($("c-tps"), ts, [{ name: "TPS", color: "#3ddc97", values: s.tps }], { min: 0, max: 20 });
    drawChart($("c-mspt"), ts, [{ name: "MSPT", color: "#f4c44e", values: s.mspt }], {});
    drawChart($("c-cpu"), ts, [{ name: "Process CPU", color: "#5b8cff", values: s.cpuPercent }], { min: 0 });
    drawChart($("c-syscpu"), ts, [{ name: "System CPU", color: "#59d6d6", values: s.systemCpuPercent || [] }], { min: 0, max: 100 });
    drawChart($("c-mem"), ts, [
      { name: "Heap used", color: "#b98cff", values: s.heapUsedMb },
      { name: "RSS", color: "#3ddc97", values: s.rssMb }
    ], { min: 0 });
    drawChart($("c-power"), ts, [{ name: "Power", color: "#f29d4e", values: s.powerW || [] }], { min: 0 });

    var series = [];
    var i = 0;
    Object.keys(d.worlds || {}).forEach(function (label) {
      var values = d.worlds[label].players || [];
      var any = values.some(function (v) { return v > 0; });
      if (!any) return;
      series.push({ name: label, color: PALETTE[i % PALETTE.length], values: values });
      i++;
    });
    drawChart($("c-worlds"), ts, series, { min: 0 });
  }

  function drawSparks() {
    var d = historyData;
    var ids = ["spark-players", "spark-tps", "spark-mspt", "spark-cpu", "spark-mem", "spark-power"];
    if (!d || !d.server) {
      ids.forEach(function (id) { drawSpark($(id), [], ""); });
      return;
    }
    var s = d.server;
    drawSpark($("spark-players"), s.playersOnline, "#3ddc97");
    drawSpark($("spark-tps"), s.tps, "#3ddc97", { min: 0, max: 20 });
    drawSpark($("spark-mspt"), s.mspt, "#f4c44e", { min: 0 });
    drawSpark($("spark-cpu"), s.cpuPercent, "#5b8cff", { min: 0 });
    drawSpark($("spark-mem"), s.heapUsedMb, "#b98cff", { min: 0 });
    drawSpark($("spark-power"), s.powerW || [], "#f29d4e", { min: 0 });
  }

  function drawSpark(canvas, values, color, opts) {
    if (!canvas) return;
    opts = opts || {};
    var dpr = window.devicePixelRatio || 1;
    var w = canvas.clientWidth || 120;
    var h = canvas.clientHeight || 30;
    canvas.width = Math.round(w * dpr);
    canvas.height = Math.round(h * dpr);
    var ctx = canvas.getContext("2d");
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, w, h);
    if (!values || values.length < 2 || !color) return;

    var finite = [];
    for (var k = 0; k < values.length; k++) {
      if (values[k] != null && !isNaN(values[k])) finite.push(values[k]);
    }
    if (!finite.length) return;
    var min = opts.min != null ? opts.min : Math.min.apply(null, finite);
    var max = opts.max != null ? opts.max : Math.max.apply(null, finite);
    if (max <= min) max = min + 1;
    var pad = 2;
    var x = function (i) { return pad + (i / (values.length - 1)) * (w - pad * 2); };
    var y = function (v) { return h - pad - ((v - min) / (max - min)) * (h - pad * 2); };

    ctx.beginPath();
    ctx.moveTo(x(0), h);
    for (var i = 0; i < values.length; i++) {
      if (values[i] == null || isNaN(values[i])) continue;
      ctx.lineTo(x(i), y(values[i]));
    }
    ctx.lineTo(x(values.length - 1), h);
    ctx.closePath();
    var grad = ctx.createLinearGradient(0, 0, 0, h);
    grad.addColorStop(0, color + "55");
    grad.addColorStop(1, color + "00");
    ctx.fillStyle = grad;
    ctx.fill();

    ctx.beginPath();
    var startedSpark = false;
    for (var j = 0; j < values.length; j++) {
      if (values[j] == null || isNaN(values[j])) { startedSpark = false; continue; }
      var px = x(j), py = y(values[j]);
      if (!startedSpark) { ctx.moveTo(px, py); startedSpark = true; } else { ctx.lineTo(px, py); }
    }
    ctx.strokeStyle = color;
    ctx.lineWidth = 1.6;
    ctx.lineJoin = "round";
    ctx.stroke();
  }

  function drawChart(canvas, labels, series, opts) {
    if (!canvas) return;
    canvas._chart = { labels: labels || [], series: series || [], opts: opts || {}, hover: null };
    renderChart(canvas);
  }

  function renderChart(canvas) {
    var chart = canvas._chart;
    if (!chart) return;
    var labels = chart.labels;
    var series = chart.series;
    var opts = chart.opts;

    var dpr = window.devicePixelRatio || 1;
    var w = canvas.clientWidth || 320;
    var h = canvas.clientHeight || 160;
    canvas.width = Math.round(w * dpr);
    canvas.height = Math.round(h * dpr);
    var ctx = canvas.getContext("2d");
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, w, h);

    ctx.font = "11px ui-sans-serif, system-ui, sans-serif";
    if (!labels.length || !series.length) {
      ctx.fillStyle = "#66739a";
      ctx.textAlign = "center";
      ctx.fillText(opts.empty || "No data", w / 2, h / 2);
      return;
    }

    // Legend wraps onto extra rows when the names (or their latest values)
    // would run past the canvas, so no series falls off the chart.
    var legendRows = series.length > 1 ? layoutLegend(ctx, series, w - 24, opts) : [];
    var legendH = legendRows.length ? legendRows.length * 15 : 0;
    var padL = 46, padR = 14, padT = legendH ? 8 + legendH : 10, padB = 22;
    var pw = w - padL - padR, ph = h - padT - padB;

    if (series.length > 1) {
      var ly = 10;
      legendRows.forEach(function (row) {
        var lx = padL;
        row.forEach(function (item) {
          ctx.fillStyle = item.s.color;
          ctx.fillRect(lx, ly - 7, 7, 7);
          ctx.fillStyle = "#8b98bf";
          ctx.textAlign = "left";
          ctx.fillText(item.text, lx + 11, ly);
          lx += item.w;
        });
        ly += 15;
      });
    }

    var all = [];
    series.forEach(function (s) {
      (s.values || []).forEach(function (v) { if (v != null && !isNaN(v)) all.push(v); });
    });
    if (!all.length) {
      ctx.fillStyle = "#66739a";
      ctx.textAlign = "center";
      ctx.fillText(opts.empty || "No data", w / 2, h / 2);
      return;
    }

    var min = opts.min != null ? opts.min : Math.min.apply(null, all);
    var max = opts.max != null ? opts.max : Math.max.apply(null, all);
    if (max <= min) max = min + 1;
    if (opts.min == null && opts.max == null) {
      var pad = (max - min) * 0.12;
      min = Math.max(0, min - pad);
      max = max + pad;
    }

    var t0 = labels[0], t1 = labels[labels.length - 1];
    if (t1 <= t0) t1 = t0 + 1;
    var x = function (t) { return padL + (t - t0) / (t1 - t0) * pw; };
    var y = function (v) { return padT + (1 - (v - min) / (max - min)) * ph; };

    ctx.strokeStyle = "rgba(94,116,178,.16)";
    ctx.lineWidth = 1;
    ctx.textAlign = "right";
    for (var g = 0; g <= 4; g++) {
      var val = min + (max - min) * g / 4;
      var yy = y(val);
      ctx.beginPath();
      ctx.moveTo(padL, yy);
      ctx.lineTo(padL + pw, yy);
      ctx.stroke();
      ctx.fillStyle = "#66739a";
      ctx.fillText(formatAxis(val), padL - 8, yy + 3);
    }

    ctx.textAlign = "center";
    ctx.fillStyle = "#66739a";
    var span = t1 - t0;
    for (var k = 0; k <= 3; k++) {
      var tt = t0 + span * k / 3;
      ctx.fillText(fmtAxisTime(tt, span), x(tt), h - 6);
    }

    ctx.save();
    ctx.beginPath();
    ctx.rect(padL, padT, pw, ph);
    ctx.clip();
    series.forEach(function (s) {
      ctx.strokeStyle = s.color;
      ctx.lineWidth = 1.7;
      ctx.beginPath();
      var started = false;
      for (var i = 0; i < labels.length; i++) {
        var v = s.values[i];
        // When bridging, a missing bucket is skipped without breaking the
        // stroke, so a line that only has data on some days still looks
        // continuous instead of full of gaps.
        if (v == null || isNaN(v)) { if (!opts.bridge) started = false; continue; }
        var px = x(labels[i]), py = y(v);
        if (!started) { ctx.moveTo(px, py); started = true; } else ctx.lineTo(px, py);
      }
      ctx.stroke();
      if (labels.length <= 60) {
        for (var j = 0; j < labels.length; j++) {
          var mv = s.values[j];
          if (mv == null || isNaN(mv)) continue;
          ctx.beginPath();
          ctx.arc(x(labels[j]), y(mv), 2.4, 0, Math.PI * 2);
          ctx.fillStyle = s.color;
          ctx.fill();
        }
      }
    });
    ctx.restore();

    if (chart.hover != null && labels[chart.hover] != null) {
      var hx = x(labels[chart.hover]);
      ctx.strokeStyle = "rgba(232,237,251,.28)";
      ctx.setLineDash([4, 4]);
      ctx.beginPath();
      ctx.moveTo(hx, padT);
      ctx.lineTo(hx, padT + ph);
      ctx.stroke();
      ctx.setLineDash([]);

      series.forEach(function (s) {
        var v = s.values[chart.hover];
        if (v == null || isNaN(v)) return;
        ctx.fillStyle = s.color;
        ctx.beginPath();
        ctx.arc(hx, y(v), 3, 0, Math.PI * 2);
        ctx.fill();
      });

      var lines = [fmtAxisTime(labels[chart.hover], span)];
      series.forEach(function (s) {
        var v = s.values[chart.hover];
        var unit = (s.suffix || "") + (opts.unit ? " " + opts.unit : "");
        lines.push(s.name + ": " + (v == null || isNaN(v) ? "-" : formatAxis(v) + unit));
      });
      var boxW = 0;
      lines.forEach(function (line) { boxW = Math.max(boxW, ctx.measureText(line).width); });
      boxW += 20;
      var boxH = 12 + lines.length * 14;
      var bx = hx + 10;
      if (bx + boxW > w - 4) bx = hx - boxW - 10;
      if (bx < 4) bx = 4;
      var by = padT + 2;
      roundRect(ctx, bx, by, boxW, boxH, 8);
      ctx.fillStyle = "rgba(7,11,22,.94)";
      ctx.fill();
      ctx.strokeStyle = "rgba(94,116,178,.4)";
      ctx.stroke();
      ctx.textAlign = "left";
      lines.forEach(function (line, idx) {
        ctx.fillStyle = idx === 0 ? "#e8edfb" : "#8b98bf";
        ctx.fillText(line, bx + 10, by + 16 + idx * 14);
      });
    }
  }

  function seriesLastValue(s) {
    var values = s.values || [];
    for (var i = values.length - 1; i >= 0; i--) {
      if (values[i] != null && !isNaN(values[i])) return values[i];
    }
    return null;
  }

  function layoutLegend(ctx, series, maxWidth, opts) {
    var rows = [], row = [], rowW = 0;
    series.forEach(function (s) {
      var text = s.legend || s.name;
      if (opts && opts.legendLast) {
        var last = seriesLastValue(s);
        if (last != null) text += " " + formatAxis(last) + (s.suffix || "");
      }
      var itemW = 14 + ctx.measureText(text).width + 14;
      if (row.length && rowW + itemW > maxWidth) {
        rows.push(row);
        row = [];
        rowW = 0;
      }
      row.push({ s: s, text: text, w: itemW });
      rowW += itemW;
    });
    if (row.length) rows.push(row);
    return rows;
  }

  function roundRect(ctx, x, y, w, h, r) {
    ctx.beginPath();
    ctx.moveTo(x + r, y);
    ctx.arcTo(x + w, y, x + w, y + h, r);
    ctx.arcTo(x + w, y + h, x, y + h, r);
    ctx.arcTo(x, y + h, x, y, r);
    ctx.arcTo(x, y, x + w, y, r);
    ctx.closePath();
  }

  function fmtAxisTime(ts, span) {
    var d = new Date(ts);
    if (span > 86400000) return (d.getMonth() + 1) + "/" + d.getDate() + " " + fmtTime(ts);
    return fmtTime(ts);
  }

  function formatAxis(v) {
    var a = Math.abs(v);
    if (a >= 1000) return (v / 1000).toFixed(1) + "k";
    if (a >= 100) return v.toFixed(0);
    if (a >= 10) return v.toFixed(1);
    return v.toFixed(2);
  }

  function attachHover(canvas) {
    if (!canvas || canvas._hoverBound) return;
    canvas._hoverBound = true;
    canvas.addEventListener("mousemove", function (e) {
      var chart = canvas._chart;
      if (!chart || !chart.labels.length) return;
      var rect = canvas.getBoundingClientRect();
      var mx = e.clientX - rect.left;
      var w = canvas.clientWidth || 320;
      var padL = 46, padR = 14;
      var pw = w - padL - padR;
      var t0 = chart.labels[0], t1 = chart.labels[chart.labels.length - 1];
      if (t1 <= t0) t1 = t0 + 1;
      var frac = Math.max(0, Math.min(1, (mx - padL) / pw));
      var target = t0 + frac * (t1 - t0);
      var best = 0, bestD = Infinity;
      for (var i = 0; i < chart.labels.length; i++) {
        var dd = Math.abs(chart.labels[i] - target);
        if (dd < bestD) { bestD = dd; best = i; }
      }
      chart.hover = best;
      renderChart(canvas);
    });
    canvas.addEventListener("mouseleave", function () {
      var chart = canvas._chart;
      if (!chart) return;
      chart.hover = null;
      renderChart(canvas);
    });
  }

  /* ---------------- wiring ---------------- */

  var ranges = $("ranges");
  if (ranges) {
    ranges.addEventListener("click", function (e) {
      var btn = e.target.closest("button[data-range]");
      if (!btn) return;
      range = btn.getAttribute("data-range");
      Array.prototype.forEach.call(this.querySelectorAll("button"), function (b) {
        b.classList.toggle("active", b === btn);
      });
      updateExports();
      fetchHistory();
      fetchWeather();
    });
  }

  var distanceRanges = $("distance-ranges");
  if (distanceRanges) {
    distanceRanges.addEventListener("click", function (e) {
      var btn = e.target.closest("button[data-range]");
      if (!btn) return;
      distanceRange = btn.getAttribute("data-range");
      Array.prototype.forEach.call(this.querySelectorAll("button"), function (b) {
        b.classList.toggle("active", b === btn);
      });
      updateExports();
      fetchDistance();
    });
  }

  ["c-tps", "c-mspt", "c-cpu", "c-syscpu", "c-mem", "c-power", "c-worlds", "c-weather", "c-distance"].forEach(function (id) {
    attachHover($(id));
  });
  ["c-price", "c-shop", "c-volume", "c-mult", "c-income", "c-fees", "c-balance"].forEach(function (id) {
    attachHover($(id));
  });

  var salesRanges = $("sales-ranges");
  if (salesRanges) {
    salesRanges.addEventListener("click", function (e) {
      var btn = e.target.closest("button[data-srange]");
      if (!btn) return;
      salesRange = btn.getAttribute("data-srange");
      Array.prototype.forEach.call(this.querySelectorAll("button"), function (b) {
        b.classList.toggle("active", b === btn);
      });
      updateExports();
      fetchSales();
    });
  }
  var salesApply = $("sales-apply");
  if (salesApply) salesApply.addEventListener("click", function () { updateExports(); fetchSales(); });
  ["sales-player", "sales-item"].forEach(function (id) {
    var el = $(id);
    if (el) el.addEventListener("keydown", function (e) {
      if (e.key === "Enter") { updateExports(); fetchSales(); }
    });
  });

  var purchaseRanges = $("purchase-ranges");
  if (purchaseRanges) {
    purchaseRanges.addEventListener("click", function (e) {
      var btn = e.target.closest("button[data-prange]");
      if (!btn) return;
      purchaseRange = btn.getAttribute("data-prange");
      Array.prototype.forEach.call(this.querySelectorAll("button"), function (b) {
        b.classList.toggle("active", b === btn);
      });
      updateExports();
      fetchPurchases();
    });
  }
  var purchaseApply = $("purchase-apply");
  if (purchaseApply) purchaseApply.addEventListener("click", function () { updateExports(); fetchPurchases(); });
  ["purchase-player", "purchase-item"].forEach(function (id) {
    var el = $(id);
    if (el) el.addEventListener("keydown", function (e) {
      if (e.key === "Enter") { updateExports(); fetchPurchases(); }
    });
  });
  var purchaseItemsBody = $("purchase-items-body");
  if (purchaseItemsBody) {
    purchaseItemsBody.addEventListener("click", function (e) {
      var tr = e.target.closest("tr[data-item]");
      if (!tr) return;
      var itemEl = $("purchase-item");
      if (itemEl) itemEl.value = tr.getAttribute("data-item");
      updateExports();
      fetchPurchases();
    });
  }

  var chartRanges = $("chart-ranges");
  if (chartRanges) {
    chartRanges.addEventListener("click", function (e) {
      var btn = e.target.closest("button[data-crange]");
      if (!btn) return;
      chartRange = btn.getAttribute("data-crange");
      Array.prototype.forEach.call(this.querySelectorAll("button"), function (b) {
        b.classList.toggle("active", b === btn);
      });
      fetchSalesChart();
    });
  }
  var chartItem = $("sales-chart-item");
  if (chartItem) chartItem.addEventListener("change", fetchSalesChart);
  var salesItemsBody = $("sales-items-body");
  if (salesItemsBody) {
    salesItemsBody.addEventListener("click", function (e) {
      var tr = e.target.closest("tr[data-item]");
      if (!tr) return;
      var sel = $("sales-chart-item");
      if (sel) sel.value = tr.getAttribute("data-item");
      fetchSalesChart();
      var sect = $("sales-chart");
      if (sect && sect.scrollIntoView) sect.scrollIntoView({ behavior: "smooth", block: "nearest" });
    });
  }

  var warehouseApply = $("warehouse-apply");
  if (warehouseApply) warehouseApply.addEventListener("click", function () { updateExports(); fetchWarehouse(); });
  var warehouseItem = $("warehouse-item");
  if (warehouseItem) warehouseItem.addEventListener("keydown", function (e) {
    if (e.key === "Enter") { updateExports(); fetchWarehouse(); }
  });

  var ordersApply = $("orders-apply");
  if (ordersApply) ordersApply.addEventListener("click", function () { updateExports(); fetchOrders(); });
  var ordersPlayer = $("orders-player");
  if (ordersPlayer) ordersPlayer.addEventListener("keydown", function (e) {
    if (e.key === "Enter") { updateExports(); fetchOrders(); }
  });
  var ordersStatus = $("orders-status");
  if (ordersStatus) ordersStatus.addEventListener("change", function () { updateExports(); fetchOrders(); });
  var ordersRange = $("orders-range");
  if (ordersRange) ordersRange.addEventListener("change", function () { updateExports(); fetchOrders(); });

  var incomeRanges = $("income-ranges");
  if (incomeRanges) {
    incomeRanges.addEventListener("click", function (e) {
      var btn = e.target.closest("button[data-irange]");
      if (!btn) return;
      incomeRange = btn.getAttribute("data-irange");
      Array.prototype.forEach.call(this.querySelectorAll("button"), function (b) {
        b.classList.toggle("active", b === btn);
      });
      updateExports();
      fetchIncome();
    });
  }

  var feeRanges = $("fee-ranges");
  if (feeRanges) {
    feeRanges.addEventListener("click", function (e) {
      var btn = e.target.closest("button[data-frange]");
      if (!btn) return;
      feeRange = btn.getAttribute("data-frange");
      Array.prototype.forEach.call(this.querySelectorAll("button"), function (b) {
        b.classList.toggle("active", b === btn);
      });
      updateExports();
      fetchFees();
    });
  }

  var ledgerRanges = $("ledger-ranges");
  if (ledgerRanges) {
    ledgerRanges.addEventListener("click", function (e) {
      var btn = e.target.closest("button[data-lrange]");
      if (!btn) return;
      ledgerRange = btn.getAttribute("data-lrange");
      Array.prototype.forEach.call(this.querySelectorAll("button"), function (b) {
        b.classList.toggle("active", b === btn);
      });
      updateExports();
      fetchLedger();
    });
  }

  var ledgerPlayerSel = $("ledger-player");
  if (ledgerPlayerSel) {
    ledgerPlayerSel.addEventListener("change", function () {
      updateExports();
      fetchLedger();
    });
  }

  var ledgerTypeSel = $("ledger-type");
  if (ledgerTypeSel) {
    ledgerTypeSel.addEventListener("change", function () {
      updateExports();
      fetchLedger();
    });
  }

  var ledgerPlayersBody = $("ledger-players-body");
  if (ledgerPlayersBody) {
    ledgerPlayersBody.addEventListener("click", function (e) {
      var tr = e.target.closest("tr[data-luuid]");
      if (!tr) return;
      var sel = $("ledger-player");
      var u = tr.getAttribute("data-luuid") || "";
      if (sel) sel.value = (sel.value === u) ? "" : u;
      updateExports();
      fetchLedger();
    });
  }

  /* ---------------- admin: whitelist (web-only) ---------------- */

  function fetchAdminWhitelist() {
    fetch(withToken("/api/admin/whitelist"), { cache: "no-store" })
      .then(function (r) { if (!r.ok) throw new Error(String(r.status)); return r.json(); })
      .then(renderAdminWhitelist)
      .catch(function () {
        setHTML("admin-wl-body", '<tr><td colspan="3" class="muted-cell">โหลดรายชื่อไม่ได้</td></tr>');
      });
  }

  function renderAdminWhitelist(d) {
    var names = (d && d.names) || [];
    setText("admin-wl-meta", ((d && d.live) ? "" : "เซิร์ฟเวอร์ยังไม่พร้อม · ") + names.length + " ชื่อ");
    if (!names.length) {
      setHTML("admin-wl-body", '<tr><td colspan="3" class="muted-cell">(ว่าง)</td></tr>');
      return;
    }
    var rows = names.map(function (n, i) {
      return '<tr><td class="muted-cell">' + (i + 1) + '</td><td>' + esc(n) + '</td>'
        + '<td><button type="button" class="btn danger" data-wl-remove="' + esc(n) + '">ลบ</button></td></tr>';
    }).join("");
    setHTML("admin-wl-body", rows);
  }

  function adminWhitelistAdd() {
    var input = $("admin-wl-name");
    var name = input ? input.value.trim() : "";
    if (!name) { setMsg("admin-wl-msg", "กรอกชื่อก่อน", "err"); return; }
    adminPost("/api/admin/whitelist/add", { name: name }).then(function (d) {
      if (d.status === 200 && d.body && d.body.ok) {
        setMsg("admin-wl-msg", (d.body.message || "เพิ่มแล้ว"), "ok");
        if (input) input.value = "";
        fetchAdminWhitelist();
      } else {
        setMsg("admin-wl-msg", adminError(d) + (d.body && d.body.message ? " — " + d.body.message : ""), "err");
      }
    }).catch(function () { setMsg("admin-wl-msg", "เชื่อมต่อไม่สําเร็จ", "err"); });
  }

  function adminWhitelistRemove(name) {
    if (!window.confirm("ลบ \"" + name + "\" ออกจาก whitelist?")) return;
    adminPost("/api/admin/whitelist/remove", { name: name }).then(function (d) {
      if (d.status === 200 && d.body && d.body.ok) {
        setMsg("admin-wl-msg", (d.body.message || "ลบแล้ว"), "ok");
        fetchAdminWhitelist();
      } else {
        setMsg("admin-wl-msg", adminError(d) + (d.body && d.body.message ? " — " + d.body.message : ""), "err");
      }
    }).catch(function () { setMsg("admin-wl-msg", "เชื่อมต่อไม่สําเร็จ", "err"); });
  }

  /* ---------------- admin: prices ---------------- */

  function fetchAdminPrices() {
    fetch(withToken("/api/admin/prices"), { cache: "no-store" })
      .then(function (r) { if (!r.ok) throw new Error(String(r.status)); return r.json(); })
      .then(function (d) {
        var when = d.updatedAt ? new Date(d.updatedAt).toLocaleString("th-TH") : "—";
        var badge = d.stale ? " · เก่า" : " · ปัจจุบัน";
        setText("admin-pr-meta",
          (d.items || 0) + " ไอเท็ม · สกุล " + (d.currency || "-")
          + " · ขาย " + d.sellPercent + "% / ซื้อ " + d.buyPercent + "%"
          + " · อัปเดต " + when + badge);
        setMsg("admin-pr-msg", d.stale
          ? "ตารางราคาไม่ได้รับการรีเฟรชมานานกว่าหนึ่งชั่วโมง"
          : "", d.stale ? "err" : "");
      })
      .catch(function () { setText("admin-pr-meta", "โหลดสถานะราคาไม่ได้"); });
  }

  function adminAnnounce() {
    var msgEl = $("admin-an-message");
    var selEl = $("admin-an-prefix-select");
    var pfxEl = $("admin-an-prefix");
    var message = msgEl ? msgEl.value.trim() : "";
    // A typed prefix wins; otherwise use the chosen preset.
    var prefix = pfxEl && pfxEl.value.trim() ? pfxEl.value.trim() : (selEl ? selEl.value : "");
    if (!message) { setMsg("admin-an-msg", "กรอกข้อความก่อน", "err"); return; }
    var btn = $("admin-an-send");
    if (btn) btn.disabled = true;
    adminPost("/api/admin/announce", { prefix: prefix, message: message }).then(function (d) {
      if (d.status === 200 && d.body && d.body.ok) {
        setMsg("admin-an-msg", (d.body.message || "ส่งแล้ว"), "ok");
        if (msgEl) { msgEl.value = ""; updateAnnounceCount(); }
      } else {
        setMsg("admin-an-msg", adminError(d) + (d.body && d.body.message ? " — " + d.body.message : ""), "err");
      }
    }).catch(function () { setMsg("admin-an-msg", "เชื่อมต่อไม่สําเร็จ", "err"); })
      .then(function () { if (btn) btn.disabled = false; });
  }

  function updateAnnounceCount() {
    var msgEl = $("admin-an-message");
    var n = msgEl ? msgEl.value.length : 0;
    setText("admin-an-count", n + "/800");
  }

  function bindAdminControls() {
    var prReload = $("admin-pr-reload");
    if (prReload) prReload.addEventListener("click", fetchAdminPrices);
    var add = $("admin-wl-add");
    if (add) add.addEventListener("click", adminWhitelistAdd);
    var reload = $("admin-wl-reload");
    if (reload) reload.addEventListener("click", fetchAdminWhitelist);
    var wlName = $("admin-wl-name");
    if (wlName) wlName.addEventListener("keydown", function (e) { if (e.key === "Enter") adminWhitelistAdd(); });
    var wlBody = $("admin-wl-body");
    if (wlBody) wlBody.addEventListener("click", function (e) {
      var t = e.target && e.target.closest ? e.target.closest("[data-wl-remove]") : null;
      if (t) adminWhitelistRemove(t.getAttribute("data-wl-remove"));
    });
    var anSend = $("admin-an-send");
    if (anSend) anSend.addEventListener("click", adminAnnounce);
    var anMsg = $("admin-an-message");
    if (anMsg) {
      anMsg.addEventListener("input", updateAnnounceCount);
      updateAnnounceCount();
    }
  }

  /* ---------------- chat & board feed ---------------- */

  var chatPlayer = "";
  var feedKind = "";

  function chatQuery() {
    var p = ["cat=player", "event=CHAT", "limit=300"];
    if (chatPlayer) p.push("player=" + encodeURIComponent(chatPlayer));
    return p.join("&");
  }

  function fetchChat() {
    fetch(withToken("/api/events?" + chatQuery()), { cache: "no-store" })
      .then(function (r) { if (!r.ok) throw new Error(String(r.status)); return r.json(); })
      .then(renderChat)
      .catch(function () {
        setHTML("chat-log", '<div class="muted-cell">โหลดแชทไม่ได้</div>');
      });
  }

  // Avatar colour + initial derived from the player name (stable per name).
  function nameColor(name) {
    var h = 0, s = String(name || "?");
    for (var i = 0; i < s.length; i++) h = (h * 31 + s.charCodeAt(i)) & 0xffff;
    return "hsl(" + (h % 360) + ",62%,62%)";
  }

  function initial(name) {
    var s = String(name == null ? "" : name).trim();
    return s ? s.charAt(0).toUpperCase() : "?";
  }

  // Board cards used to carry light markdown (**bold**, __underline__, `code`);
  // strip it and collapse whitespace so cards read cleanly on the web.
  function dcText(s) {
    return String(s == null ? "" : s)
      .replace(/\*\*/g, "").replace(/__/g, "").replace(/`/g, "")
      .replace(/\s+/g, " ").trim();
  }

  function renderChat(d) {
    // The API returns newest first; show oldest first like a chat window.
    var rows = (d.events || []).slice().reverse();
    setText("c-lines", rows.length ? String(rows.length) : "0");
    var log = $("chat-log");
    if (!log) return;
    if (!rows.length) {
      log.innerHTML = '<div class="chat-empty">ยังไม่มีข้อความแชท</div>';
      return;
    }
    var lastPlayer = null;
    log.innerHTML = rows.map(function (e) {
      var name = e.player || "?";
      var grouped = name === lastPlayer;
      lastPlayer = name;
      return '<div class="chat-msg' + (grouped ? " grouped" : "") + '">'
        + '<span class="chat-avatar' + (grouped ? " ghost" : "") + '"'
        + (grouped ? "" : ' style="background:' + esc(nameColor(name)) + '"') + '>'
        + (grouped ? "" : esc(initial(name))) + '</span>'
        + '<span class="chat-name' + (grouped ? " ghost" : "") + '" title="' + esc(name) + '">'
        + esc(name) + '</span>'
        + '<span class="chat-text">' + esc(e.detail || "") + '</span>'
        + '<span class="chat-time">' + esc(fmtTime(e.t)) + '</span>'
        + '</div>';
    }).join("");
    log.scrollTop = log.scrollHeight;
  }

  function fetchFeed() {
    var url = "/api/feed?limit=100" + (feedKind ? "&kind=" + encodeURIComponent(feedKind) : "");
    fetch(withToken(url), { cache: "no-store" })
      .then(function (r) { if (!r.ok) throw new Error(String(r.status)); return r.json(); })
      .then(renderFeed)
      .catch(function () {
        setHTML("feed-cards", '<div class="muted-cell">โหลดประกาศไม่ได้</div>');
      });
  }

  function dcColor(c) {
    if (typeof c === "number") return "#" + ("000000" + (c & 0xffffff).toString(16)).slice(-6);
    return "#5b8cff";
  }

  function renderFeed(d) {
    var rows = d.feed || [];
    setText("f-count", rows.length ? String(rows.length) : "0");
    setHTML("feed-cards", rows.length ? rows.map(function (e) {
      var em = e.embed || {};
      var fields = em.fields || [];
      var isAuction = e.kind === "auction";
      var color = dcColor(em.color);
      return '<article class="dc-card" style="--dc-accent:' + esc(color) + '">'
        + '<header class="dc-head">'
        + '<span class="dc-kind ' + (isAuction ? "auction" : "order") + '">'
        + (isAuction ? "ประมูล" : "ออเดอร์") + '</span>'
        + '<span class="dc-title">' + esc(dcText(em.title) || "-") + '</span>'
        + '<time class="dc-time">' + esc(e.t ? new Date(e.t).toLocaleString() : "") + '</time>'
        + '</header>'
        + (fields.length ? '<div class="dc-fields">' + fields.map(function (f) {
            return '<div class="dc-field"><span>' + esc(f.name || "")
              + '</span><b>' + esc(dcText(f.value) || "-") + '</b></div>';
          }).join("") + '</div>' : '')
        + (em.footer && em.footer.text ? '<footer class="dc-foot">' + esc(dcText(em.footer.text)) + '</footer>' : '')
        + '</article>';
    }).join("") : '<div class="chat-empty">ยังไม่มีประกาศออเดอร์หรือประมูล</div>');
  }

  function bindFeedControls() {
    var apply = $("chat-apply");
    if (apply) apply.addEventListener("click", function () {
      var el = $("chat-player");
      chatPlayer = el ? el.value.trim() : "";
      fetchChat();
    });
    var clear = $("chat-clear");
    if (clear) clear.addEventListener("click", function () {
      var el = $("chat-player");
      if (el) el.value = "";
      chatPlayer = "";
      fetchChat();
    });
    var p = $("chat-player");
    if (p) p.addEventListener("keydown", function (ev) {
      if (ev.key === "Enter") { chatPlayer = p.value.trim(); fetchChat(); }
    });
    var fk = $("feed-kind");
    if (fk) fk.addEventListener("change", function () { feedKind = fk.value; fetchFeed(); });
    var fa = $("feed-apply");
    if (fa) fa.addEventListener("click", function () {
      var el = $("feed-kind");
      feedKind = el ? el.value : "";
      fetchFeed();
    });
  }

  /* ---------------- pages & navigation ---------------- */

  var PAGES = [
    { id: "index", href: "index.html", label: "ภาพรวม" },
    { id: "economy", href: "economy.html", label: "เศรษฐกิจ" },
    { id: "fees", href: "fees.html", label: "ค่าธรรมเนียม" },
    { id: "market", href: "market.html", label: "ร้านค้าเซิร์ฟเวอร์" },
    { id: "orders", href: "orders.html", label: "กระดานออเดอร์" },
    { id: "feed", href: "feed.html", label: "แชท & ประกาศ" },
    { id: "integrations", href: "integrations.html", label: "ม็อด & อัปเดต" },
    { id: "admin", href: "admin.html", label: "ผู้ดูแล" },
    { id: "about", href: "about.html", label: "เกี่ยวกับ" }
  ];

  function renderTopbar() {
    var host = $("topbar");
    if (!host) return;
    var nav = PAGES.map(function (p) {
      return '<a class="btn navlink' + (p.id === PAGE ? " active" : "") + '" href="'
        + esc(withToken(p.href)) + '">' + esc(p.label) + '</a>';
    }).join("");
    var status = PAGE === "index"
      ? '<span class="live-pill" id="live-pill"><span class="dot" id="dot"></span><span id="conn">Connecting...</span></span>'
        + '<span class="updated" id="updated">-</span>'
      : "";
    host.innerHTML =
      '<div class="brand">'
      + '<div class="logo" aria-hidden="true"><svg viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="1.8" stroke-linejoin="round">'
      + '<path d="M12 2.6 20 7v10l-8 4.4L4 17V7z"/><path d="M4 7l8 4.4L20 7M12 11.4V21.4"/></svg></div>'
      + '<div><h1>Time SMP</h1><div class="tagline">Live server status</div></div>'
      + '</div>'
      + '<div class="top-right">' + status + '<nav class="nav">' + nav + '</nav></div>';
  }

  function boot() {
    renderTopbar();
    updateExports();
    window.addEventListener("resize", drawAll);
    window.addEventListener("orientationchange", drawAll);

    if (PAGE === "index") {
      fetchStatus();
      fetchPower();
      fetchHistory();
      fetchWeather();
      fetchDistance();
      setInterval(fetchStatus, REFRESH_MS);
      setInterval(fetchPower, 60000);
      setInterval(fetchHistory, 60000);
      setInterval(fetchWeather, 60000);
      setInterval(fetchDistance, 60000);
    } else if (PAGE === "economy") {
      fetchLedger();
      fetchSales();
      fetchPurchases();
      fetchIncome();
      setInterval(fetchLedger, 60000);
      setInterval(fetchSales, 60000);
      setInterval(fetchPurchases, 60000);
      setInterval(fetchIncome, 60000);
    } else if (PAGE === "fees") {
      fetchFees();
      setInterval(fetchFees, 60000);
    } else if (PAGE === "market") {
      fetchWarehouse();
      setInterval(fetchWarehouse, 60000);
    } else if (PAGE === "orders") {
      fetchOrders();
      setInterval(fetchOrders, 60000);
    } else if (PAGE === "feed") {
      bindFeedControls();
      fetchChat();
      fetchFeed();
      setInterval(fetchChat, 15000);
      setInterval(fetchFeed, 15000);
    } else if (PAGE === "integrations") {
      fetchMods();
      setInterval(function () { fetchMods(false); }, 300000);
    } else if (PAGE === "admin") {
      bindAdminControls();
      fetchAdminPrices();
      fetchAdminWhitelist();
    }
  }

  boot();
})();
