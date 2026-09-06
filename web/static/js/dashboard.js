/* 팜톡 관제 시스템 - 대시보드 화면 로직 */
(function () {
  "use strict";

  const REFRESH_MS = 10000;
  const state = {
    siteId: 1,
    username: "evk0402",
    timezone: "Asia/Seoul",
    range: "24h",
    chartSensorId: null,
    autoRefresh: true,
    sound: false,
    lastAlarmId: null,
    snapshot: null,
    timer: null,
  };

  const $ = function (id) { return document.getElementById(id); };
  const chart = new window.SensorChart($("sensor-chart"));

  /* ---------------------------------------------------------------- 유틸 */
  async function api(path, options) {
    const response = await fetch(path, Object.assign({ headers: { "Content-Type": "application/json" } }, options));
    if (!response.ok) {
      let detail = response.statusText;
      try { detail = (await response.json()).detail || detail; } catch (err) { /* 무시 */ }
      throw new Error(detail);
    }
    return response.status === 204 ? null : response.json();
  }

  function fmtClock(iso) {
    if (!iso) return "-";
    const date = new Date(iso);
    const dateText = date.toLocaleDateString("ko-KR", {
      timeZone: state.timezone, year: "numeric", month: "2-digit", day: "2-digit", weekday: "short",
    });
    const timeText = date.toLocaleTimeString("ko-KR", {
      timeZone: state.timezone, hour12: false, hour: "2-digit", minute: "2-digit", second: "2-digit",
    });
    return dateText + " " + timeText;
  }

  function fmtHM(iso) {
    return iso ? new Date(iso).toLocaleTimeString("ko-KR", {
      timeZone: state.timezone, hour12: false, hour: "2-digit", minute: "2-digit",
    }) : "-";
  }

  function fmtShort(iso) {
    if (!iso) return "-";
    const parts = new Intl.DateTimeFormat("ko-KR", {
      timeZone: state.timezone, month: "2-digit", day: "2-digit",
      hour: "2-digit", minute: "2-digit", hour12: false,
    }).formatToParts(new Date(iso)).reduce(function (acc, part) {
      acc[part.type] = part.value;
      return acc;
    }, {});
    return parts.month + "-" + parts.day + " " + parts.hour + ":" + parts.minute;
  }

  function fmtDate(iso) {
    if (!iso) return "-";
    return new Date(iso).toLocaleDateString("sv-SE", { timeZone: state.timezone });
  }

  function toast(message, isError) {
    const el = $("toast");
    el.textContent = message;
    el.className = "toast" + (isError ? " error" : "");
    el.hidden = false;
    clearTimeout(toast._timer);
    toast._timer = setTimeout(function () { el.hidden = true; }, 2600);
  }

  function el(tag, className, html) {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (html !== undefined) node.innerHTML = html;
    return node;
  }

  function beep() {
    if (!state.sound) return;
    try {
      const ctx = new (window.AudioContext || window.webkitAudioContext)();
      const osc = ctx.createOscillator();
      const gain = ctx.createGain();
      osc.frequency.value = 880;
      gain.gain.value = 0.04;
      osc.connect(gain).connect(ctx.destination);
      osc.start();
      setTimeout(function () { osc.stop(); ctx.close(); }, 180);
    } catch (err) { /* 오디오 미지원 환경 무시 */ }
  }

  /* ------------------------------------------------------------ 상단 도구 */
  const TOOLS = [
    { key: "autoRefresh", icon: "refresh", title: "자동 새로고침" },
    { key: "sound", icon: "volume", title: "알람 소리" },
    { key: "engineTick", icon: "play", title: "제어 엔진 즉시 실행" },
    { key: "fullscreen", icon: "maximize", title: "전체 화면" },
    { key: "health", icon: "check", title: "시스템 상태 확인" },
  ];

  function renderTools() {
    const wrap = $("topbar-tools");
    wrap.innerHTML = "";
    TOOLS.forEach(function (tool) {
      const button = el("button", state[tool.key] ? "on" : "", window.Icons.icon(tool.icon, 17));
      button.type = "button";
      button.title = tool.title;
      button.addEventListener("click", function () { onTool(tool, button); });
      wrap.appendChild(button);
    });
  }

  async function onTool(tool, button) {
    if (tool.key === "autoRefresh") {
      state.autoRefresh = !state.autoRefresh;
      button.classList.toggle("on", state.autoRefresh);
      toast(state.autoRefresh ? "자동 새로고침 켜짐" : "자동 새로고침 꺼짐");
      return;
    }
    if (tool.key === "sound") {
      state.sound = !state.sound;
      button.classList.toggle("on", state.sound);
      toast(state.sound ? "알람 소리 켜짐" : "알람 소리 꺼짐");
      return;
    }
    if (tool.key === "fullscreen") {
      if (document.fullscreenElement) document.exitFullscreen();
      else document.documentElement.requestFullscreen().catch(function () {});
      return;
    }
    if (tool.key === "engineTick") {
      try {
        const result = await api("/api/engine/tick", { method: "POST" });
        toast("엔진 실행: 자동 " + result.automation.length + "건 / 일정 " + result.schedule.length + "건");
        await load();
      } catch (err) { toast(err.message, true); }
      return;
    }
    if (tool.key === "health") {
      try {
        const health = await api("/api/health?site_id=" + state.siteId);
        toast("시스템 상태: " + health.label + " · 미확인 알람 " + health.unacknowledged_alarms + "건");
      } catch (err) { toast(err.message, true); }
    }
  }

  /* ------------------------------------------------------------ 렌더링 */
  function renderHeader(data) {
    const select = $("site-select");
    if (!select.options.length) {
      (data.site ? [data.site] : []).forEach(function (site) {
        const option = document.createElement("option");
        option.value = site.id;
        option.textContent = site.name;
        select.appendChild(option);
      });
    }
    $("clock").textContent = fmtClock(data.server_time);
    $("user-name").textContent = data.user ? data.user.username : "-";

    const pill = $("system-pill");
    pill.className = "status-pill" + (data.status.state === "normal" ? "" : data.status.state === "stale" ? " warn" : " error");
    $("system-pill-text").textContent = data.status.label;

    const unread = data.status.unacknowledged_alarms;
    const badge = $("alarm-badge");
    badge.textContent = unread > 99 ? "99+" : String(unread);
    badge.style.display = unread ? "block" : "none";

    const current = data.weather.current;
    $("weather-chip").innerHTML = current
      ? window.Icons.icon(current.condition, 15) + "<span>" + (current.condition || "-") + "</span>"
      : "";
  }

  function renderWeather(data) {
    const current = data.weather.current || {};
    $("weather-icon").innerHTML = window.Icons.icon(current.condition || "sun", 46);
    $("weather-temp").textContent = current.temperature != null ? current.temperature.toFixed(0) + "°C" : "--°C";
    $("weather-cond").textContent = current.condition || "-";

    const metrics = [
      { icon: "droplet", label: "습도", value: current.humidity != null ? Math.round(current.humidity) + "%" : "-" },
      { icon: "rain", label: "강수", value: current.precipitation || "-" },
      { icon: "wind", label: "풍속", value: current.wind_speed != null ? current.wind_speed + "m/s" : "-" },
      { icon: "compass", label: "풍향", value: current.wind_dir || "-" },
    ];
    $("weather-metrics").innerHTML = metrics.map(function (m) {
      return '<div class="metric">' + window.Icons.icon(m.icon, 17) +
        '<div><div class="metric-label">' + m.label + '</div><div class="metric-value">' + m.value + "</div></div></div>";
    }).join("");

    $("weather-forecast").innerHTML = (data.weather.forecast || []).map(function (day) {
      return '<div class="forecast-day"><div class="day">' + day.day_label + "</div>" +
        window.Icons.icon(day.condition, 16) +
        '<div class="temps">' + (day.temp_min != null ? day.temp_min + "°" : "-") + " / " +
        (day.temp_max != null ? day.temp_max + "°" : "-") + "</div></div>";
    }).join("");
  }

  function renderNotices(data) {
    const list = $("notice-list");
    list.innerHTML = "";
    if (!data.notices.length) {
      list.appendChild(el("li", "empty-state", "등록된 공지가 없습니다"));
      return;
    }
    data.notices.forEach(function (notice) {
      const item = el("li");
      item.innerHTML =
        '<span class="tag tag-' + notice.category + '">' + notice.category + "</span>" +
        '<span class="notice-title" title="' + (notice.body || notice.title) + '">' + notice.title + "</span>" +
        '<span class="notice-date">' + fmtDate(notice.published_at) + "</span>";
      list.appendChild(item);
    });
  }

  function renderAlarms(data) {
    const list = $("alarm-list");
    list.innerHTML = "";
    if (!data.alarms.length) {
      list.appendChild(el("li", "empty-state", "발생한 알람이 없습니다"));
      return;
    }
    data.alarms.slice(0, 6).forEach(function (alarm) {
      const item = el("li");
      const value = alarm.value != null ? " " + Number(alarm.value).toFixed(1) + (alarm.unit || "") : "";
      item.innerHTML =
        window.Icons.icon("alert", 15) +
        '<span class="tag level-' + alarm.level + '">' + alarm.level_label + "</span>" +
        '<span class="alarm-text">' + alarm.sensor_name + value +
        ' <span class="value">· ' + fmtShort(alarm.occurred_at) + "</span></span>";
      item.title = alarm.message;
      list.appendChild(item);
    });

    const newest = data.alarms[0];
    if (newest && state.lastAlarmId !== null && newest.id !== state.lastAlarmId) beep();
    if (newest) state.lastAlarmId = newest.id;
  }

  function renderQuickControls(data) {
    const grid = $("quick-grid");
    grid.innerHTML = "";
    data.quick_controls.forEach(function (device) {
      const button = el("button", "quick-item" + (device.active ? " on" : ""));
      button.type = "button";
      button.innerHTML = window.Icons.icon(device.device_type, 20) +
        '<div class="quick-name">' + device.name + "</div>" +
        '<div class="quick-state">' + device.state_label + "</div>";
      button.title = device.house_name + " · 마지막 변경 " + fmtHM(device.updated_at);
      button.addEventListener("click", function () { toggleDevice(device, button); });
      grid.appendChild(button);
    });
  }

  async function toggleDevice(device, button) {
    button.classList.add("busy");
    try {
      const result = await api("/api/devices/" + device.id + "/toggle?actor=" + encodeURIComponent(state.username), { method: "POST" });
      toast(result.device_name + " → " + result.next_state_label);
      await load();
    } catch (err) {
      toast(err.message, true);
      button.classList.remove("busy");
    }
  }

  function sensorTile(sensor) {
    return '<div class="sensor-tile" data-type="' + sensor.sensor_type + '">' +
      window.Icons.icon(sensor.sensor_type, 19) +
      '<div class="sensor-name">' + sensor.name + "</div>" +
      '<div class="sensor-value">' + sensor.display + "</div></div>";
  }

  function renderSensors(data) {
    $("external-sensors").innerHTML = data.sensors.external.map(sensorTile).join("") ||
      '<p class="empty-state">외부 센서가 없습니다</p>';

    const wrap = $("internal-sensors");
    wrap.innerHTML = data.sensors.internal.map(function (house) {
      return '<div class="house-block"><p class="house-name">' + house.house_name +
        (house.crop ? " · " + house.crop : "") + "</p>" +
        '<div class="sensor-grid">' + house.sensors.map(sensorTile).join("") + "</div></div>";
    }).join("") || '<p class="empty-state">내부 센서가 없습니다</p>';
  }

  function switchCell(checked, onChange, ariaLabel) {
    const label = el("label", "switch");
    const input = document.createElement("input");
    input.type = "checkbox";
    input.checked = checked;
    if (ariaLabel) input.setAttribute("aria-label", ariaLabel);
    input.addEventListener("change", function () { onChange(input); });
    label.appendChild(input);
    label.appendChild(el("span", "slider"));
    return label;
  }

  function renderAutomations(data) {
    const body = $("automation-rows");
    body.innerHTML = "";
    if (!data.automations.length) {
      body.appendChild(el("tr", "", '<td colspan="6" class="empty-state">등록된 자동 제어가 없습니다</td>'));
      return;
    }
    data.automations.forEach(function (rule) {
      const row = el("tr");
      row.innerHTML =
        "<td>" + rule.name + "</td>" +
        '<td class="muted">' + rule.house_name + "</td>" +
        '<td class="muted">' + rule.device_name + "</td>" +
        '<td class="muted">' + rule.condition_text + "</td>" +
        '<td class="action-' + rule.action + '">' + rule.action_label + "</td>";
      const cell = el("td", "col-toggle");
      cell.appendChild(switchCell(rule.enabled, function (input) {
        setEnabled("/api/automations/" + rule.id + "/enabled", input, rule.name);
      }, rule.name + " 자동 제어 사용"));
      row.appendChild(cell);
      body.appendChild(row);
    });
  }

  function renderSchedules(data) {
    const body = $("schedule-rows");
    body.innerHTML = "";
    if (!data.schedules.length) {
      body.appendChild(el("tr", "", '<td colspan="6" class="empty-state">등록된 일정 제어가 없습니다</td>'));
      return;
    }
    data.schedules.forEach(function (schedule) {
      const row = el("tr");
      row.innerHTML =
        "<td>" + schedule.name + "</td>" +
        '<td class="muted">' + schedule.house_name + "</td>" +
        '<td class="muted">' + schedule.device_name + "</td>" +
        '<td class="muted">' + schedule.schedule_label + "</td>" +
        '<td class="action-' + schedule.action + '">' + schedule.action_label + "</td>";
      const cell = el("td", "col-toggle");
      cell.appendChild(switchCell(schedule.enabled, function (input) {
        setEnabled("/api/schedules/" + schedule.id + "/enabled", input, schedule.name);
      }, schedule.name + " 일정 제어 사용"));
      row.appendChild(cell);
      row.title = schedule.next_run_at ? "다음 실행 " + fmtShort(schedule.next_run_at) : "";
      body.appendChild(row);
    });
  }

  async function setEnabled(url, input, name) {
    const next = input.checked;
    input.disabled = true;
    try {
      await api(url, { method: "PATCH", body: JSON.stringify({ enabled: next }) });
      toast(name + " " + (next ? "사용" : "미사용"));
    } catch (err) {
      input.checked = !next;
      toast(err.message, true);
    } finally {
      input.disabled = false;
    }
  }

  function renderLogs(data) {
    const list = $("log-list");
    list.innerHTML = "";
    const logs = data.logs.filter(function (log) { return log.result !== "skipped"; }).slice(0, 5);
    if (!logs.length) {
      list.appendChild(el("li", "empty-state", "오늘 제어 이력 없음"));
      return;
    }
    logs.forEach(function (log) {
      const item = el("li");
      item.innerHTML =
        '<span class="log-time">' + fmtHM(log.created_at) + "</span>" +
        '<span class="log-source source-' + log.source + '">' + log.source_label + "</span>" +
        "<span>" + log.device_name + " · " + log.action_label + "</span>";
      list.appendChild(item);
    });
  }

  function renderSummary(data) {
    const items = [
      { icon: "greenhouse", cls: "", label: "온실", value: data.summary.houses },
      { icon: "chip", cls: "blue", label: "센서", value: data.summary.sensors },
      { icon: "robot", cls: "amber", label: "자동제어", value: data.summary.automations },
      { icon: "clock", cls: "purple", label: "일정제어", value: data.summary.schedules },
    ];
    $("summary-grid").innerHTML = items.map(function (item) {
      return '<div class="summary-item"><div class="summary-icon ' + item.cls + '">' +
        window.Icons.icon(item.icon, 16) + "</div><div>" +
        '<div class="summary-label">' + item.label + "</div>" +
        '<div class="summary-value">' + item.value + "</div></div></div>";
    }).join("");

    const today = data.today;
    const cards = [
      {
        label: "평균 기온", cls: "warm", trend: today.temperature_trend,
        value: today.avg_temperature != null ? today.avg_temperature + "°C" : "-",
      },
      {
        label: "평균 습도", cls: "cool", trend: today.humidity_trend,
        value: today.avg_humidity != null ? today.avg_humidity + "%" : "-",
      },
      { label: "총 강수량", cls: "info", trend: "flat", value: today.precipitation_label },
      { label: "일사량", cls: "info", trend: "flat", value: today.solar_label },
    ];
    $("today-grid").innerHTML = cards.map(function (card) {
      const trendClass = card.trend === "up" ? " trend-up" : card.trend === "down" ? " trend-down" : "";
      return '<div class="today-item"><div class="today-label">' + card.label + "</div>" +
        '<div class="today-value ' + card.cls + trendClass + '">' + card.value + "</div></div>";
    }).join("");
  }

  function renderChartSensors(data) {
    const wrap = $("chart-sensors");
    const sensors = data.sensors.all;
    if (!state.chartSensorId && sensors.length) state.chartSensorId = sensors[0].sensor_id;
    wrap.innerHTML = "";
    sensors.forEach(function (sensor) {
      const button = el("button", "chart-sensor" + (sensor.sensor_id === state.chartSensorId ? " active" : ""));
      button.type = "button";
      const prefix = sensor.house_name ? sensor.house_name + " " : "";
      button.innerHTML = window.Icons.icon(sensor.sensor_type, 14) + "<span>" + prefix + sensor.name + "</span>";
      button.addEventListener("click", function () {
        state.chartSensorId = sensor.sensor_id;
        renderChartSensors(state.snapshot);
        loadChart();
      });
      wrap.appendChild(button);
    });
  }

  async function loadChart() {
    if (!state.chartSensorId) return;
    try {
      const data = await api("/api/sensors/" + state.chartSensorId + "/readings?range=" + state.range);
      const count = chart.setData(data.points, { range: state.range, unit: data.sensor.unit });
      $("chart-empty").hidden = count >= 2;
    } catch (err) {
      $("chart-empty").hidden = false;
      toast(err.message, true);
    }
  }

  function renderFooter(data) {
    $("footer-system").textContent = data.status.label;
    $("footer-updated").textContent = fmtClock(data.server_time);
    $("footer-server").textContent = data.status.server_label;
  }

  /* ------------------------------------------------------------ 로드 */
  async function load() {
    try {
      const data = await api("/api/dashboard?site_id=" + state.siteId + "&username=" + encodeURIComponent(state.username));
      state.snapshot = data;
      state.timezone = data.site.timezone || state.timezone;
      renderHeader(data);
      renderWeather(data);
      renderNotices(data);
      renderAlarms(data);
      renderQuickControls(data);
      renderSensors(data);
      renderAutomations(data);
      renderSchedules(data);
      renderLogs(data);
      renderSummary(data);
      renderChartSensors(data);
      renderFooter(data);
      window.Icons.hydrate(document);
    } catch (err) {
      $("footer-server").textContent = "연결 실패";
      toast("데이터를 불러오지 못했습니다: " + err.message, true);
    }
  }

  function bind() {
    $("refresh-button").addEventListener("click", function () { load(); loadChart(); });
    $("alarm-button").addEventListener("click", async function () {
      try {
        const result = await api("/api/alarms/ack-all?site_id=" + state.siteId, { method: "POST" });
        toast("알람 " + result.acknowledged + "건을 확인 처리했습니다.");
        load();
      } catch (err) { toast(err.message, true); }
    });
    $("range-buttons").addEventListener("click", function (event) {
      const button = event.target.closest("button[data-range]");
      if (!button) return;
      state.range = button.dataset.range;
      Array.prototype.forEach.call(this.querySelectorAll("button"), function (b) {
        b.classList.toggle("active", b === button);
      });
      loadChart();
    });
    $("site-select").addEventListener("change", function () {
      state.siteId = Number(this.value);
      state.chartSensorId = null;
      load().then(loadChart);
    });
    setInterval(function () {
      $("clock").textContent = fmtClock(new Date().toISOString());
    }, 1000);
  }

  async function start() {
    window.Icons.hydrate(document);
    renderTools();
    bind();
    await load();
    await loadChart();
    state.timer = setInterval(function () {
      if (!state.autoRefresh || document.hidden) return;
      load();
      loadChart();
    }, REFRESH_MS);
  }

  document.addEventListener("DOMContentLoaded", start);
})();
