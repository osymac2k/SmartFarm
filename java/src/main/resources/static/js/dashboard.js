/* 팜톡 관제 시스템 - 대시보드 화면 로직 */
(function () {
  "use strict";

  const REFRESH_MS = 10000;
  const REQUEST_LIMIT_MS = 30000;
  const TOKEN_KEY = "smartfarm.token";
  const state = {
    siteId: 1,
    token: null,
    user: null,
    timezone: "Asia/Seoul",
    range: "24h",
    chartSensorId: null,
    autoRefresh: true,
    sound: false,
    lastAlarmId: null,
    snapshot: null,
    requested: 0,  // 화면 데이터 요청 번호와, 그중 화면에 그린 마지막 번호
    rendered: 0,
    busy: new Map(),  // 처리 중인 제어 요청의 경로와, 요청한 값
    loginFrom: null,  // 로그인 창을 띄운 버튼
    timer: null,
  };

  const $ = function (id) { return document.getElementById(id); };
  const chart = new window.SensorChart($("sensor-chart"));

  /* ---------------------------------------------------------------- 유틸 */
  async function api(path, options) {
    const headers = { "Content-Type": "application/json" };
    const token = state.token;
    if (token) headers.Authorization = "Bearer " + token;
    // 응답이 끝내 오지 않아도 버튼이 잠긴 채 남지 않게 시간을 제한한다(오래된 브라우저에는 이 기능이 없다)
    const signal = AbortSignal.timeout ? AbortSignal.timeout(REQUEST_LIMIT_MS) : undefined;
    let response;
    let body = null;
    try {
      response = await fetch(path, Object.assign({ headers: headers, signal: signal }, options));
      if (response.status !== 204) body = await response.json();
    } catch (err) {
      if (!response || response.ok) throw new Error("서버에 연결할 수 없습니다.");
    }
    if (!response.ok) {
      if (response.status === 401 && path !== "/api/auth/login") {
        // 그사이 새로 로그인했다면 늦게 도착한 이전 요청 때문에 로그아웃하지 않는다
        if (state.token === token) {
          setToken(null);
          openLogin();
        }
      }
      throw new Error((body && body.detail) || "서버 오류 (" + response.status + ")");
    }
    return body;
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

  /* 서버에서 받은 문자열은 반드시 이 함수를 거쳐 HTML 에 넣는다. */
  function esc(value) {
    return String(value == null ? "" : value).replace(/[&<>"']/g, function (ch) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[ch];
    });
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

  /* ------------------------------------------------------------ 로그인 */
  function setToken(token) {
    const previous = state.token;
    state.token = token;
    if (!token) state.user = null;
    try {
      if (token) localStorage.setItem(TOKEN_KEY, token);
      // 그사이 다른 탭에서 새로 로그인했다면 그 로그인은 지우지 않는다
      else if (localStorage.getItem(TOKEN_KEY) === previous) localStorage.removeItem(TOKEN_KEY);
    } catch (err) { /* 저장소를 쓸 수 없으면 새로고침할 때 다시 로그인한다 */ }
    renderUser();
  }

  function renderUser() {
    $("user-name").textContent = state.user ? state.user.username : "로그인";
    $("user-button").title = state.user ? "로그아웃" : "로그인";
  }

  function openLogin() {
    $("login-error").textContent = "";
    if ($("login-dialog").open) return;
    state.loginFrom = document.activeElement && document.activeElement.dataset.key;
    $("login-dialog").showModal();
  }

  async function submitLogin(event) {
    event.preventDefault();
    const form = event.target;
    try {
      const session = await api("/api/auth/login", {
        method: "POST",
        body: JSON.stringify({ username: form.username.value.trim(), password: form.password.value }),
      });
      state.user = session;
      setToken(session.token);
      form.password.value = "";
      $("login-dialog").close();
      toast(session.display_name + "님, 로그인했습니다.");
    } catch (err) {
      $("login-error").textContent = err.message;
    }
  }

  async function onUserButton() {
    if (!state.token) { openLogin(); return; }
    if (!window.confirm("로그아웃할까요?")) return;
    try { await api("/api/auth/logout", { method: "POST" }); } catch (err) { /* 서버가 꺼져 있어도 이 화면에서는 로그아웃한다 */ }
    setToken(null);
  }

  /* 제어 요청 전에 로그인 여부를 확인한다. 권한 검사는 서버가 한다. */
  function requireLogin() {
    if (state.token) return true;
    openLogin();
    return false;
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
      runEngine(button);
      return;
    }
    if (tool.key === "health") {
      try {
        const health = await api("/api/health?site_id=" + state.siteId);
        toast("시스템 상태: " + health.label + " · 미확인 알람 " + health.unacknowledged_alarms + "건");
      } catch (err) { toast(err.message, true); }
    }
  }

  async function runEngine(button) {
    const path = "/api/engine/tick";
    if (state.busy.has(path) || !requireLogin()) return;
    state.busy.set(path, true);
    button.classList.add("busy");
    try {
      const result = await api(path, { method: "POST" });
      const done = function (items) { return items.filter(function (item) { return !item.error; }).length; };
      toast("엔진 실행: 자동 " + done(result.automation) + "건 / 일정 " + done(result.schedule) + "건");
    } catch (err) {
      toast(err.message, true);
    }
    await load();  // 실패한 것처럼 보여도 장비가 움직였을 수 있다
    state.busy.delete(path);
    button.classList.remove("busy");
  }

  /* ------------------------------------------------------------ 렌더링 */
  /* 목록을 새로 만들어도 키보드로 고른 버튼에 그대로 머물게 한다. */
  function keepFocus(render) {
    const key = document.activeElement && document.activeElement.dataset.key;
    render();
    focusKey(key);
  }

  function focusKey(key) {
    const node = key && document.querySelector('[data-key="' + key + '"]');
    if (node) node.focus({ preventScroll: true });
  }

  function renderHeader(data, token) {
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
    // 로그인 정보는 서버가 토큰을 확인한 결과를 따른다(만료되면 로그아웃 상태로 바뀐다).
    // 이 요청을 보낸 뒤에 로그인하거나 로그아웃했다면 그 결과를 유지한다.
    if (state.token === token) {
      if (token && !data.user) setToken(null);
      state.user = data.user;
      renderUser();
    }

    const pill = $("system-pill");
    pill.className = "status-pill" + (data.status.state === "normal" ? "" : data.status.state === "stale" ? " warn" : " error");
    $("system-pill-text").textContent = data.status.label;
    pill.title = data.status.stale_sensors.length ? "값이 들어오지 않는 센서: " + data.status.stale_sensors.join(", ") : "";

    const unread = data.status.unacknowledged_alarms;
    const badge = $("alarm-badge");
    badge.textContent = unread > 99 ? "99+" : String(unread);
    badge.style.display = unread ? "block" : "none";

    const current = data.weather.current;
    $("weather-chip").innerHTML = current
      ? window.Icons.icon(current.condition, 15) + "<span>" + esc(current.condition || "-") + "</span>"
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
        '<div><div class="metric-label">' + m.label + '</div><div class="metric-value">' + esc(m.value) + "</div></div></div>";
    }).join("");

    $("weather-forecast").innerHTML = (data.weather.forecast || []).map(function (day) {
      return '<div class="forecast-day"><div class="day">' + esc(day.day_label) + "</div>" +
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
        '<span class="tag tag-' + esc(notice.category) + '">' + esc(notice.category) + "</span>" +
        '<span class="notice-title" title="' + esc(notice.body || notice.title) + '">' + esc(notice.title) + "</span>" +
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
        '<span class="tag level-' + esc(alarm.level) + '">' + esc(alarm.level_label) + "</span>" +
        '<span class="alarm-text">' + esc(alarm.sensor_name + value) +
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
      const path = "/api/devices/" + device.id + "/control";
      const button = el("button", "quick-item" + (device.active ? " on" : "") + (state.busy.has(path) ? " busy" : ""));
      button.type = "button";
      button.dataset.key = path;
      button.innerHTML = window.Icons.icon(device.device_type, 20) +
        '<div class="quick-name">' + esc(device.name) + "</div>" +
        '<div class="quick-state">' + esc(device.state_label) + "</div>";
      button.title = device.house_name + " · 마지막 변경 " + fmtHM(device.updated_at);
      button.addEventListener("click", function () { toggleDevice(device, path); });
      grid.appendChild(button);
    });
  }

  /* 화면에 보이던 상태의 반대를 명시해서 보낸다. 그사이 상태가 바뀌었거나
     같은 요청이 두 번 전달돼도 사용자가 의도한 상태가 된다. */
  function toggleDevice(device, path) {
    const openClose = device.control_kind === "openclose";
    const action = device.active ? (openClose ? "close" : "off") : (openClose ? "open" : "on");
    command("POST", path, "action", action, function (result) {
      return result.changed ? result.device_name + " → " + result.next_state_label : result.message;
    });
  }

  function setEnabled(path, enabled, name) {
    command("PATCH", path, "enabled", enabled, function () { return name + " " + (enabled ? "사용" : "미사용"); });
  }

  /* 제어 요청을 보낸다. 결과가 화면에 반영될 때까지, 그사이 화면이 자동으로 갱신돼도 다시 누를 수 없다. */
  async function command(method, path, key, value, describe) {
    if (state.busy.has(path)) return;
    if (!requireLogin()) { renderControls(state.snapshot); return; }
    state.busy.set(path, value);
    renderControls(state.snapshot);
    try {
      toast(describe(await api(path, { method: method, body: JSON.stringify({ [key]: value }) })));
    } catch (err) {
      toast(err.message, true);
    }
    // 실패한 것처럼 보여도 서버에서는 실행됐을 수 있으므로 항상 다시 조회한다
    await load();
    state.busy.delete(path);
    renderControls(state.snapshot);
  }

  function renderControls(data) {
    keepFocus(function () {
      renderQuickControls(data);
      renderAutomations(data);
      renderSchedules(data);
    });
  }

  function sensorTile(sensor) {
    return '<div class="sensor-tile" data-type="' + esc(sensor.sensor_type) + '">' +
      window.Icons.icon(sensor.sensor_type, 19) +
      '<div class="sensor-name">' + esc(sensor.name) + "</div>" +
      '<div class="sensor-value">' + esc(sensor.display) + "</div></div>";
  }

  function renderSensors(data) {
    $("external-sensors").innerHTML = data.sensors.external.map(sensorTile).join("") ||
      '<p class="empty-state">외부 센서가 없습니다</p>';

    const wrap = $("internal-sensors");
    wrap.innerHTML = data.sensors.internal.map(function (house) {
      return '<div class="house-block"><p class="house-name">' +
        esc(house.house_name + (house.crop ? " · " + house.crop : "")) + "</p>" +
        '<div class="sensor-grid">' + house.sensors.map(sensorTile).join("") + "</div></div>";
    }).join("") || '<p class="empty-state">내부 센서가 없습니다</p>';
  }

  function switchCell(path, item, ariaLabel) {
    const busy = state.busy.has(path);
    const label = el("label", "switch" + (busy ? " busy" : ""));
    const input = document.createElement("input");
    input.type = "checkbox";
    input.dataset.key = path;
    input.checked = busy ? state.busy.get(path) : item.enabled;
    input.setAttribute("aria-label", ariaLabel);
    input.setAttribute("aria-disabled", String(busy));  // disabled 로 막으면 키보드 위치를 잃는다
    input.addEventListener("click", function (event) { if (busy) event.preventDefault(); });
    input.addEventListener("change", function () { setEnabled(path, input.checked, item.name); });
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
        "<td>" + esc(rule.name) + "</td>" +
        '<td class="muted">' + esc(rule.house_name) + "</td>" +
        '<td class="muted">' + esc(rule.device_name) + "</td>" +
        '<td class="muted">' + esc(rule.condition_text) + "</td>" +
        '<td class="action-' + esc(rule.action) + '">' + esc(rule.action_label) + "</td>";
      const cell = el("td", "col-toggle");
      cell.appendChild(switchCell("/api/automations/" + rule.id + "/enabled", rule, rule.name + " 자동 제어 사용"));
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
        "<td>" + esc(schedule.name) + "</td>" +
        '<td class="muted">' + esc(schedule.house_name) + "</td>" +
        '<td class="muted">' + esc(schedule.device_name) + "</td>" +
        '<td class="muted">' + esc(schedule.schedule_label) + "</td>" +
        '<td class="action-' + esc(schedule.action) + '">' + esc(schedule.action_label) + "</td>";
      const cell = el("td", "col-toggle");
      cell.appendChild(switchCell("/api/schedules/" + schedule.id + "/enabled", schedule, schedule.name + " 일정 제어 사용"));
      row.appendChild(cell);
      row.title = schedule.next_run_at ? "다음 실행 " + fmtShort(schedule.next_run_at) : "";
      body.appendChild(row);
    });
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
        '<span class="log-source source-' + esc(log.source) + '">' + esc(log.source_label) + "</span>" +
        "<span>" + esc(log.device_name + " · " + log.action_label) +
        (log.result === "failed" ? ' <em class="log-failed">실행 안 됨</em>' : "") + "</span>";
      item.title = log.message || "";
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
        '<div class="today-value ' + card.cls + trendClass + '">' + esc(card.value) + "</div></div>";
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
      button.dataset.key = "sensor-" + sensor.sensor_id;
      const prefix = sensor.house_name ? sensor.house_name + " " : "";
      button.innerHTML = window.Icons.icon(sensor.sensor_type, 14) + "<span>" + esc(prefix + sensor.name) + "</span>";
      button.addEventListener("click", function () {
        state.chartSensorId = sensor.sensor_id;
        keepFocus(function () { renderChartSensors(state.snapshot); });
        loadChart();
      });
      wrap.appendChild(button);
    });
  }

  async function loadChart() {
    if (!state.chartSensorId) return;
    const sensorId = state.chartSensorId;
    const range = state.range;
    try {
      const data = await api("/api/sensors/" + sensorId + "/readings?range=" + range);
      if (sensorId !== state.chartSensorId || range !== state.range) return;  // 그사이 다른 센서나 구간을 골랐다
      const count = chart.setData(data.points, { range: range, unit: data.sensor.unit });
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
    const token = state.token;
    const request = ++state.requested;
    try {
      const data = await api("/api/dashboard?site_id=" + state.siteId);
      if (request < state.rendered) return;  // 더 나중에 요청한 화면을 이미 그렸다
      state.rendered = request;
      state.snapshot = data;
      state.timezone = data.site.timezone || state.timezone;
      renderHeader(data, token);
      renderWeather(data);
      renderNotices(data);
      renderAlarms(data);
      renderControls(data);
      renderSensors(data);
      renderLogs(data);
      renderSummary(data);
      keepFocus(function () { renderChartSensors(data); });
      renderFooter(data);
      window.Icons.hydrate(document);
    } catch (err) {
      $("footer-server").textContent = "연결 실패";
      toast("데이터를 불러오지 못했습니다: " + err.message, true);
    }
  }

  function bind() {
    $("refresh-button").addEventListener("click", function () { load(); loadChart(); });
    $("user-button").addEventListener("click", onUserButton);
    $("login-form").addEventListener("submit", submitLogin);
    $("login-cancel").addEventListener("click", function () { $("login-dialog").close(); });
    // 로그인 창이 떠 있는 동안 목록을 다시 그렸으므로, 누르던 버튼을 찾아 돌아간다
    $("login-dialog").addEventListener("close", function () { focusKey(state.loginFrom); });
    // 누르고 있는 Enter 는 버튼을 되풀이해 누른다. 장비가 열림과 닫힘을 반복하지 않게 한 번만 받는다
    document.addEventListener("keydown", function (event) {
      if (event.key === "Enter" && event.repeat) event.preventDefault();
    });
    $("alarm-button").addEventListener("click", async function () {
      if (!requireLogin()) return;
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
    document.addEventListener("visibilitychange", function () {
      if (!document.hidden && state.autoRefresh) { load(); loadChart(); }
    });
    setInterval(function () {
      $("clock").textContent = fmtClock(new Date().toISOString());
    }, 1000);
  }

  async function start() {
    try { state.token = localStorage.getItem(TOKEN_KEY); } catch (err) { /* 로그인 없이 시작 */ }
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
