/* 캔버스 라인 차트 (외부 라이브러리 없이 구현) */
(function (global) {
  "use strict";

  const COLORS = {
    line: "#2fd4a7",
    fillTop: "rgba(47, 212, 167, 0.30)",
    fillBottom: "rgba(47, 212, 167, 0.02)",
    grid: "#1e2836",
    axis: "#64748b",
  };

  function niceStep(range, targetTicks) {
    if (range <= 0) return 1;
    const rough = range / targetTicks;
    const power = Math.pow(10, Math.floor(Math.log10(rough)));
    const candidates = [1, 2, 2.5, 5, 10];
    for (const candidate of candidates) {
      if (candidate * power >= rough) return candidate * power;
    }
    return 10 * power;
  }

  function formatTime(date, rangeKey) {
    if (rangeKey === "7d") {
      return date.toLocaleDateString("ko-KR", { month: "numeric", day: "numeric" });
    }
    return date.toLocaleTimeString("ko-KR", { hour: "2-digit", minute: "2-digit" });
  }

  function SensorChart(canvas) {
    this.canvas = canvas;
    this.ctx = canvas.getContext("2d");
    this.points = [];
    this.rangeKey = "24h";
    this.unit = "";
    const self = this;
    this._onResize = function () { self.draw(); };
    global.addEventListener("resize", this._onResize);
  }

  SensorChart.prototype.setData = function (points, options) {
    this.points = (points || []).filter(function (p) { return p.value !== null && p.value !== undefined; });
    this.rangeKey = (options && options.range) || "24h";
    this.unit = (options && options.unit) || "";
    this.draw();
    return this.points.length;
  };

  SensorChart.prototype.draw = function () {
    const canvas = this.canvas;
    const ctx = this.ctx;
    const dpr = global.devicePixelRatio || 1;
    const cssWidth = canvas.clientWidth || 600;
    const cssHeight = canvas.clientHeight || 220;

    canvas.width = Math.floor(cssWidth * dpr);
    canvas.height = Math.floor(cssHeight * dpr);
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, cssWidth, cssHeight);
    if (this.points.length < 2) return;

    const padding = { top: 12, right: 12, bottom: 26, left: 42 };
    const width = cssWidth - padding.left - padding.right;
    const height = cssHeight - padding.top - padding.bottom;

    const values = this.points.map(function (p) { return Number(p.value); });
    const times = this.points.map(function (p) { return new Date(p.measured_at).getTime(); });
    let min = Math.min.apply(null, values);
    let max = Math.max.apply(null, values);
    if (min === max) { min -= 1; max += 1; }

    const step = niceStep(max - min, 4);
    const axisMin = Math.floor(min / step) * step;
    const axisMax = Math.ceil(max / step) * step;
    const tMin = times[0];
    const tMax = times[times.length - 1] || tMin + 1;

    const x = function (t) { return padding.left + ((t - tMin) / (tMax - tMin || 1)) * width; };
    const y = function (v) { return padding.top + height - ((v - axisMin) / (axisMax - axisMin || 1)) * height; };

    // 가로 그리드 + Y축 라벨
    ctx.font = "10px system-ui, sans-serif";
    ctx.textBaseline = "middle";
    for (let v = axisMin; v <= axisMax + 1e-9; v += step) {
      const py = y(v);
      ctx.strokeStyle = COLORS.grid;
      ctx.lineWidth = 1;
      ctx.beginPath();
      ctx.moveTo(padding.left, py + 0.5);
      ctx.lineTo(padding.left + width, py + 0.5);
      ctx.stroke();
      ctx.fillStyle = COLORS.axis;
      ctx.textAlign = "right";
      ctx.fillText(String(Math.round(v * 100) / 100), padding.left - 8, py);
    }

    // 영역 채우기
    const gradient = ctx.createLinearGradient(0, padding.top, 0, padding.top + height);
    gradient.addColorStop(0, COLORS.fillTop);
    gradient.addColorStop(1, COLORS.fillBottom);
    ctx.beginPath();
    ctx.moveTo(x(times[0]), y(values[0]));
    for (let i = 1; i < values.length; i += 1) ctx.lineTo(x(times[i]), y(values[i]));
    ctx.lineTo(x(times[times.length - 1]), padding.top + height);
    ctx.lineTo(x(times[0]), padding.top + height);
    ctx.closePath();
    ctx.fillStyle = gradient;
    ctx.fill();

    // 선
    ctx.beginPath();
    ctx.moveTo(x(times[0]), y(values[0]));
    for (let i = 1; i < values.length; i += 1) ctx.lineTo(x(times[i]), y(values[i]));
    ctx.strokeStyle = COLORS.line;
    ctx.lineWidth = 1.8;
    ctx.lineJoin = "round";
    ctx.stroke();

    // X축 라벨
    ctx.fillStyle = COLORS.axis;
    ctx.textAlign = "center";
    ctx.textBaseline = "top";
    const labelCount = Math.max(2, Math.min(8, Math.floor(width / 90)));
    for (let i = 0; i <= labelCount; i += 1) {
      const t = tMin + ((tMax - tMin) * i) / labelCount;
      const text = formatTime(new Date(t), this.rangeKey);
      // 맨 끝 라벨이 캔버스 밖으로 잘리지 않게 안쪽으로 당긴다
      const half = ctx.measureText(text).width / 2;
      ctx.fillText(text, Math.max(half, Math.min(cssWidth - half, x(t))), padding.top + height + 8);
    }
  };

  global.SensorChart = SensorChart;
})(window);
