"use strict";

const icons = {
  pulse: '<path d="M2 12h5l3-7 4 14 3-7h5"/>',
  history: '<path d="M3 11a9 9 0 1 1 2 7M3 5v6h6m3-4v5l3 2"/>',
  play: '<path d="m8 5 12 7-12 7z" fill="currentColor" stroke="none"/>',
  pause: '<path d="M9 5v14m6-14v14" stroke-width="3"/>',
  stop: '<rect x="6" y="6" width="12" height="12" rx="1" fill="currentColor"/>',
  map: '<path d="m3 6 6-3 6 3 6-3v15l-6 3-6-3-6 3zm6-3v15m6-12v15"/>',
  target: '<circle cx="12" cy="12" r="7"/><circle cx="12" cy="12" r="2"/><path d="M12 2v3m0 14v3M2 12h3m14 0h3"/>',
  timer: '<circle cx="12" cy="14" r="7"/><path d="M9 2h6m-3 5V2m0 8v4l2 1m4-7 2-2"/>',
  route: '<circle cx="6" cy="18" r="2"/><circle cx="18" cy="6" r="2"/><path d="M8 18h9a3 3 0 0 0 0-6H7a3 3 0 0 1 0-6h9"/>',
  speed: '<path d="M4 18a9 9 0 1 1 16 0H4zm8-4 4-4M7 11l1 1m4-5v2m5 3 1-1"/>',
  bolt: '<path d="m13 2-8 12h6l-1 8 9-12h-6z"/>',
  chart: '<path d="M4 4v16h16M8 15l4-4 3 2 4-6"/>',
  share: '<path d="M12 16V3m-4 4 4-4 4 4M5 11v9h14v-9"/>',
  flag: '<path d="M5 21V4m0 1c5-4 9 4 14 0v10c-5 4-9-4-14 0"/>'
};
const el = id => document.getElementById(id);
function paintIcon(node) {
  node.innerHTML = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' + icons[node.dataset.icon] + '</svg>';
}
document.querySelectorAll("[data-icon]").forEach(paintIcon);

const DEFAULT_GOAL_METERS = 42195;
const MILE = 1609.344;
const GPS_GAP = 30000;
const STALE_AFTER = 15000;
const HISTORY_KEY = "mileline.runs";
const UNIT_KEY = "mileline.units";
const GOAL_KEY = "mileline.goalMeters";
const goalFormat = new Intl.NumberFormat(undefined, { maximumFractionDigits:3 });
const TILE_URL = "https://tile.openstreetmap.org/{z}/{x}/{y}.png";
let history = readStorage(HISTORY_KEY, []);
let unit = readStorage(UNIT_KEY, "km") === "mi" ? "mi" : "km";
const savedGoal = readStorage(GOAL_KEY, DEFAULT_GOAL_METERS);
let goalMeters = validGoal(savedGoal) ? savedGoal : DEFAULT_GOAL_METERS;
let run = null;
let lastRun = null;
let watch = null;
let liveLocation = null;
let locationState = "waiting";
let followLocation = false;
let watcherGeneration = 0;
let wakeLock = null;
let wakePending = false;
let zoomDelta = 0;
let mapRevision = "";
let splitRevision = "";
const tiles = new Map();
const android = window.MilelineAndroid;
const nativeRecording = typeof android?.readRecordingEvents === "function";
const heartRateSupported = typeof android?.readHeartRate === "function";
const healthImportSupported = android?.supportsHeartRateImport?.() === true;
let healthImportEntry = null;
let heartRateDeviceSelected = false;
let recordingOffset = 0;
let recordingRequestPending = false;
if (android) el("storage-note").textContent = "Run history is stored on this device.";
const brand = getComputedStyle(document.documentElement).getPropertyValue("--brand").trim();
const canvas = el("route");
const ctx = canvas.getContext("2d");

function readStorage(key, fallback) {
  try { return JSON.parse(localStorage.getItem(key)) ?? fallback; }
  catch { return fallback; }
}
function writeStorage(key, value) {
  try {
    localStorage.setItem(key, JSON.stringify(value));
    return true;
  } catch {
    el("storage-note").textContent = "Browser storage is unavailable or full.";
    return false;
  }
}
function metersBetween(a, b) {
  const turn = Math.PI / 180;
  const dLat = (b.lat - a.lat) * turn;
  const dLon = (b.lon - a.lon) * turn;
  const h = Math.sin(dLat / 2) ** 2 + Math.cos(a.lat * turn) * Math.cos(b.lat * turn) * Math.sin(dLon / 2) ** 2;
  return 12742000 * Math.asin(Math.sqrt(Math.min(1, Math.max(0, h))));
}
function activeTime(session, now = Date.now()) {
  return session.active + (session.since === null ? 0 : Math.max(0, now - session.since));
}
function clock(milliseconds, hours = true) {
  const total = Math.floor(milliseconds / 1000);
  const pad = n => String(n).padStart(2, "0");
  const tail = pad(total % 60);
  if (!hours) return Math.floor(total / 60) + ":" + tail;
  return pad(Math.floor(total / 3600)) + ":" + pad(Math.floor(total / 60) % 60) + ":" + tail;
}
function paceString(mps, length) {
  return Number.isFinite(mps) && mps >= 0.35 ? clock(Math.round(length / mps) * 1000, false) : "—";
}
function unitLength() { return unit === "km" ? 1000 : MILE; }

function validGoal(meters) {
  return Number.isFinite(meters) && meters > 0;
}
function openGoalEditor() {
  const input = el("goal-input");
  input.value = Number((goalMeters / unitLength()).toPrecision(12));
  el("goal-input-unit").textContent = unit;
  el("goal-error").textContent = "";
  input.removeAttribute("aria-invalid");
  el("goal-dialog").showModal();
  input.select();
}
function saveGoal(event) {
  event.preventDefault();
  const input = el("goal-input");
  const distance = input.valueAsNumber * unitLength();
  if (!validGoal(distance)) {
    el("goal-error").textContent = "Enter a distance greater than zero.";
    input.setAttribute("aria-invalid", "true");
    input.focus();
    return;
  }
  const displayedGoal = Number((goalMeters / unitLength()).toPrecision(12));
  if (input.valueAsNumber !== displayedGoal) {
    goalMeters = distance;
    writeStorage(GOAL_KEY, goalMeters);
  }
  el("goal-dialog").close();
  render();
}
function renderGoal(meters) {
  const target = goalMeters / unitLength();
  const formatted = target < 0.001
    ? target.toPrecision(3)
    : goalFormat.format(target);
  const label = formatted + " " + unit;
  const percent = Math.min(100, 100 * (meters / goalMeters));
  const progress = el("progress");
  progress.setAttribute("aria-valuenow", percent.toFixed(1));
  progress.setAttribute("aria-valuetext", (meters / unitLength()).toFixed(2) + " of " + label);
  el("progress-fill").style.width = percent + "%";
  el("goal").textContent = label;
  el("edit-goal").setAttribute("aria-label", "Edit distance goal of " + label);
}

function setGps(message) {
  if (el("gps-message").textContent !== message) el("gps-message").textContent = message;
}
function resetMap() {
  zoomDelta = 0;
  followLocation = false;
  el("recenter").setAttribute("aria-pressed", "false");
  mapRevision = "";
}
function start() {
  if (run) return;
  if (nativeRecording) {
    requestRecording();
    return;
  }
  createRun(Date.now());
  startWatch();
  holdScreen();
  render();
}
function createRun(startTime) {
  run = { state:"acquiring", start:startTime, active:0, since:null, meters:0, speed:null,
    anchor:null, points:[], marks:[], heartRate:[], activeWindows:[], lastSample:null, segment:0 };
  resetMap();
  setGps("Waiting for a GPS fix to start recording.");
}
function requestRecording() {
  recordingRequestPending = true;
  android.startRecording();
  render();
}
window.onRecordingRequest = result => {
  recordingRequestPending = false;
  if (result === "permission") gpsFailure({ code:1 });
  else if (result === "unavailable") setGps("Unable to start GPS recording. Check that Location is on, then try again.");
  syncRecording();
  render();
};
function syncRecording() {
  if (!nativeRecording) return;
  const events = JSON.parse(android.readRecordingEvents(recordingOffset));
  recordingOffset += events.length;
  for (const [type, time, ...values] of events) {
    if (type === "start" || type === "resume") {
      clearWatch();
      liveLocation = null;
      locationState = "waiting";
      if (type === "start") createRun(time);
      else acquireFix();
    } else if (type === "fix") {
      const [lat, lon, accuracy, speed] = values;
      receivePosition({ coords:{ latitude:lat, longitude:lon, accuracy, speed }, timestamp:time }, true);
    } else if (type === "heartRate") {
      if (run.state === "running") run.heartRate.push([activeTime(run, time), values[0]]);
    } else if (type === "pause") {
      pauseAt(time);
    } else if (type === "unavailable") {
      run.speed = null;
      locationState = "unavailable";
      setGps("GPS is unavailable. Turn on Location or wait for a fix outdoors.");
    } else if (type === "error") {
      pauseAt(time);
      locationState = "unavailable";
      setGps("GPS recording stopped. Check that Location is on, then try again.");
    }
  }
}
function startWatch() {
  if (watch !== null || document.hidden || (nativeRecording && run)) return;
  if (!navigator.geolocation || !window.isSecureContext) {
    gpsFailure({ code:1 });
    return;
  }
  locationState = "waiting";
  const generation = ++watcherGeneration;
  watch = navigator.geolocation.watchPosition(
    position => { if (generation === watcherGeneration) receivePosition(position); },
    error => { if (generation === watcherGeneration) gpsFailure(error); },
    { enableHighAccuracy:true, timeout:15000, maximumAge:0 }
  );
}
function clearWatch() {
  watcherGeneration++;
  if (watch !== null) navigator.geolocation.clearWatch(watch);
  watch = null;
}
function gpsFailure(error) {
  locationState = error.code === 1 ? "blocked" : "unavailable";
  if (error.code === 1) {
    liveLocation = null;
    clearWatch();
    if (run && run.state !== "paused") {
      if (run.points.length) pause();
      else {
        run = null;
        releaseScreen();
      }
    }
    setGps(android ? "Allow precise location in Android app settings, then retry." : "Allow location in browser settings, then retry.");
  } else if (run && run.state !== "paused") {
    run.speed = null;
    setGps("GPS signal unavailable. Move outdoors or wait for a fix.");
  }
  render();
}
function receivePosition({ coords, timestamp }, recorded = false) {
  const point = { lat:coords.latitude, lon:coords.longitude, accuracy:coords.accuracy, t:timestamp };
  if (!Number.isFinite(point.t) || (!recorded && Date.now() - point.t > STALE_AFTER)
      || point.t <= (liveLocation?.t ?? 0)) return;
  if (!Number.isFinite(point.lat) || !Number.isFinite(point.lon) || !Number.isFinite(point.accuracy) || point.accuracy > 100) {
    locationState = "weak";
    if (run && run.state !== "paused") {
      run.speed = null;
      setGps("GPS accuracy is low. Waiting for a stronger fix.");
    }
    if (!recorded) render();
    return;
  }

  if (!run && !lastRun && !liveLocation) setGps("Tap Start run to record your route.");
  liveLocation = point;
  locationState = point.accuracy <= 35 ? "ready" : "weak";
  if (run && run.state !== "paused") {
    if (locationState === "ready") {
      recordPosition(point, coords.speed, recorded ? point.t : Date.now());
      setGps(recorded ? "GPS active · Recording continues in the background."
        : "GPS active · Keep this page open during your run.");
    } else {
      run.speed = null;
      setGps("GPS accuracy is low. Waiting for a stronger fix.");
    }
  }
  if (!recorded) render();
}
function recordPosition(point, reportedSpeed, time) {
  const anchor = run.anchor;
  if (!anchor || point.t - (run.lastSample ?? 0) > GPS_GAP) {
    if (anchor) run.segment++;
    if (run.since === null) run.since = time;
    run.state = "running";
    addPoint(point, 0, null, time);
    return;
  }
  const distance = metersBetween(anchor, point);
  const seconds = (point.t - anchor.t) / 1000;
  const deviceSpeed = Number.isFinite(reportedSpeed) && reportedSpeed >= 0 && reportedSpeed <= 12 ? reportedSpeed : null;
  const minMovement = Math.max(3, Math.min(10, (point.accuracy + anchor.accuracy) / 3));
  if (distance / seconds > 12) return;
  if (distance >= minMovement && deviceSpeed !== 0) {
    const measured = deviceSpeed ?? distance / seconds;
    addPoint(point, distance, run.speed === null ? measured : run.speed * .35 + measured * .65, time);
  } else if (deviceSpeed !== null || seconds >= 5) {
    run.speed = deviceSpeed ?? 0;
  }
  run.lastSample = point.t;
}
function addPoint(point, increment, mps, time) {
  const segmentStart = run.anchor === null || run.anchor.segment !== run.segment;
  const elapsed = activeTime(run, time);
  if (segmentStart) run.marks.push({ meters:run.meters, elapsed });
  run.meters += increment;
  run.speed = mps;
  run.anchor = { ...point, segment:run.segment };
  run.lastSample = point.t;
  run.points.push(run.anchor);
  if (increment) run.marks.push({ meters:run.meters, elapsed });
}
function breakTrack() {
  if (run.anchor) run.segment++;
  run.anchor = null;
  run.speed = null;
  run.lastSample = null;
}
function pause() {
  if (nativeRecording) {
    android.pauseRecording();
    syncRecording();
  } else {
    pauseAt(Date.now());
  }
  render();
}
function pauseAt(time) {
  if (run.since !== null && time > run.since) run.activeWindows.push([run.since, time]);
  run.active = activeTime(run, time);
  run.since = null;
  run.state = "paused";
  breakTrack();
  releaseScreen();
  setGps("Session paused.");
}
function acquireFix() {
  run.state = "acquiring";
  setGps("Waiting for a GPS fix to resume recording.");
}
function resume() {
  if (nativeRecording) {
    requestRecording();
    return;
  }
  acquireFix();
  startWatch();
  holdScreen();
  render();
}
function finish() {
  if (!run || recordingRequestPending) return;
  if (nativeRecording) {
    android.pauseRecording();
    syncRecording();
  }
  const completed = run;
  const finishedAt = Date.now();
  completed.elapsed = activeTime(completed, finishedAt);
  if (completed.since !== null && finishedAt > completed.since) completed.activeWindows.push([completed.since, finishedAt]);
  completed.saved = false;
  if (completed.points.length) {
    const id = String(completed.start);
    const entry = { id, start:completed.start, elapsed:completed.elapsed, meters:completed.meters,
      points:completed.points, activeWindows:completed.activeWindows };
    if (completed.heartRate.length) entry.heartRate = completed.heartRate;
    history = [entry, ...history];
    completed.saved = writeStorage(HISTORY_KEY, history);
  }
  releaseScreen();
  run = null;
  if (nativeRecording) {
    android.clearRecording();
    recordingOffset = 0;
    startWatch();
  }
  if (completed.points.length) lastRun = completed;
  resetMap();
  if (completed.saved) setGps("Run saved to History.");
  else if (completed.points.length) setGps("Run is available in History for this visit. Device storage is full or unavailable.");
  else setGps("No GPS route was recorded.");
  render();
}
async function holdScreen() {
  if (document.hidden || !run || run.state === "paused") return;
  if (nativeRecording) return;
  if (android) {
    android.keepScreenOn?.(true);
    return;
  }
  if (!navigator.wakeLock || wakePending || wakeLock) return;
  wakePending = true;
  try {
    const session = run;
    const lock = await navigator.wakeLock.request("screen");
    if (run !== session || run.state === "paused") {
      await lock.release();
      return;
    }
    wakeLock = lock;
    lock.addEventListener("release", () => { if (wakeLock === lock) wakeLock = null; });
  } catch {
    // GPS recording can continue without a screen wake lock.
  } finally { wakePending = false; }
}
function releaseScreen() {
  if (android && !nativeRecording) android.keepScreenOn?.(false);
  if (wakeLock) {
    wakeLock.release().catch(() => {});
    wakeLock = null;
  }
}
document.addEventListener("visibilitychange", () => {
  if (document.hidden) {
    clearWatch();
    if (!nativeRecording && run && run.state !== "paused") breakTrack();
  } else {
    syncRecording();
    if (locationState !== "blocked") startWatch();
    holdScreen();
    render();
  }
});

function mercator(point) {
  const sine = Math.sin(Math.max(-85.0511, Math.min(85.0511, point.lat)) * Math.PI / 180);
  return { x:(point.lon + 180) / 360, y:.5 - Math.log((1 + sine) / (1 - sine)) / (4 * Math.PI) };
}
function drawMap() {
  const map = el("map");
  const width = map.clientWidth;
  const height = map.clientHeight;
  if (!width || !height) return;
  const route = run?.points ?? [];
  const revision = [run?.start, route.length, liveLocation?.t, locationState, width, height, zoomDelta, followLocation].join("/");
  if (revision === mapRevision) return;
  mapRevision = revision;

  const pixelRatio = window.devicePixelRatio || 1;
  canvas.width = Math.round(width * pixelRatio);
  canvas.height = Math.round(height * pixelRatio);
  ctx.setTransform(pixelRatio, 0, 0, pixelRatio, 0, 0);
  if (!liveLocation) {
    updateTiles(null);
    el("map-scale").hidden = true;
    return;
  }

  const here = mercator(liveLocation);
  const world = route.map(mercator).map(p => ({ x:p.x - Math.round(p.x - here.x), y:p.y }));
  let minX = here.x, maxX = here.x, minY = here.y, maxY = here.y;
  for (const p of world) {
    minX = Math.min(minX, p.x);
    maxX = Math.max(maxX, p.x);
    minY = Math.min(minY, p.y);
    maxY = Math.max(maxY, p.y);
  }
  const fit = followLocation ? 16 : Math.min(16, Math.floor(Math.log2(Math.min(
    Math.max(1, width - 88) / (256 * (maxX - minX)),
    Math.max(1, height - 90) / (256 * (maxY - minY))
  ))));
  const zoom = Math.max(2, Math.min(19, fit + zoomDelta));
  const scale = 256 * 2 ** zoom;
  const centeredOnLocation = followLocation || zoomDelta > 0;
  const centerX = centeredOnLocation ? here.x : (minX + maxX) / 2;
  const centerY = centeredOnLocation ? here.y : (minY + maxY) / 2;
  const left = centerX * scale - width / 2;
  const top = centerY * scale - height / 2;
  updateTiles({ left, top, width, height, zoom });
  const project = p => ({ x:p.x * scale - left, y:p.y * scale - top });

  const screen = world.map(project);
  drawLine(screen, route, "#26140e", 9);
  drawLine(screen, route, brand, 4.5);
  if (screen.length > 1) dot(screen[0], 5, "#26140e", brand);
  const marker = project(here);
  const current = locationState === "ready" || locationState === "weak";
  dot(marker, 12, current ? brand + "50" : "#e1e7d850");
  dot(marker, 6, current ? brand : "#a9b0a0", "#26140e");
  const metersPerPixel = Math.cos(liveLocation.lat * Math.PI / 180) * 40075016.686 / scale;
  const demand = metersPerPixel * 75 / unitLength();
  const exponent = 10 ** Math.floor(Math.log10(demand));
  const display = ([5, 2, 1].find(step => step * exponent <= demand) ?? 1) * exponent;
  const widthPx = Math.max(25, display * unitLength() / metersPerPixel);
  el("map-scale").hidden = false;
  el("map-scale").style.width = widthPx + "px";
  el("map-scale").textContent = unit === "km" && display < 1 ? Math.round(display * 1000) + " m" : Number(display.toPrecision(2)) + " " + unit;
}

function drawLine(points, locations, color, width) {
  ctx.beginPath();
  ctx.lineJoin = "round";
  ctx.lineCap = "round";
  ctx.lineWidth = width;
  ctx.strokeStyle = color;
  points.forEach((point, i) => {
    if (i === 0 || locations[i].segment !== locations[i - 1].segment) ctx.moveTo(point.x, point.y);
    else ctx.lineTo(point.x, point.y);
  });
  ctx.stroke();
}
function dot(point, radius, fill, outline) {
  ctx.beginPath();
  ctx.arc(point.x, point.y, radius, 0, Math.PI * 2);
  ctx.fillStyle = fill;
  ctx.fill();
  if (outline) {
    ctx.strokeStyle = outline;
    ctx.lineWidth = 2;
    ctx.stroke();
  }
}
function updateTiles(view) {
  const used = new Set();
  if (view) {
    const { left, top, width, height, zoom } = view;
    const count = 2 ** zoom;
    for (let x = Math.floor(left / 256); x <= Math.floor((left + width) / 256); x++) {
      for (let y = Math.max(0, Math.floor(top / 256)); y < count && y <= Math.floor((top + height) / 256); y++) {
        const key = zoom + "/" + x + "/" + y;
        used.add(key);
        if (!tiles.has(key)) {
          const tile = new Image();
          tile.alt = "";
          tile.draggable = false;
          tile.hidden = true;
          tile.addEventListener("load", () => {
            tile.hidden = false;
            el("credit").hidden = false;
          });
          tile.src = TILE_URL.replace("{z}", zoom).replace("{x}", (x % count + count) % count).replace("{y}", y);
          el("tiles").append(tile);
          tiles.set(key, tile);
        }
        tiles.get(key).style.transform = "translate(" + Math.round(x * 256 - left) + "px," + Math.round(y * 256 - top) + "px)";
      }
    }
  }
  for (const [key, tile] of tiles) {
    if (!used.has(key)) {
      tile.remove();
      tiles.delete(key);
    }
  }
  el("credit").hidden = ![...tiles.values()].some(tile => !tile.hidden);
}

function render() {
  const session = run ?? lastRun;
  const active = Boolean(run);
  const state = run?.state ?? (session ? "complete" : "idle");
  const length = unitLength();
  const elapsed = active ? activeTime(run) : session?.elapsed ?? 0;
  const meters = session?.meters ?? 0;
  const speed = run && locationState === "ready" && Date.now() - (run.lastSample ?? 0) < STALE_AFTER ? run.speed : null;
  const status = { idle:"STANDBY", acquiring:"FINDING GPS", running:"RECORDING", paused:"PAUSED", complete:"COMPLETE" };
  el("run-status").dataset.mode = state;
  el("run-status").textContent = status[state];
  el("timer").textContent = clock(elapsed);
  el("distance").textContent = (meters / length).toFixed(2);
  el("distance-unit").textContent = unit;
  el("speed").textContent = speed === null ? "—" : (speed * 3600 / length).toFixed(1);
  el("speed-unit").textContent = unit + "/h";
  el("pace").textContent = paceString(speed, length);
  el("average").textContent = paceString(elapsed > 0 ? meters * 1000 / elapsed : null, length);
  for (const node of document.querySelectorAll(".pace-unit")) node.textContent = "min/" + unit;
  renderGoal(meters);
  const main = !active ? ["play", "Start run"] : state === "paused" ? ["play", "Resume"] : ["pause", "Pause"];
  if (el("primary-icon").dataset.icon !== main[0]) {
    el("primary-icon").dataset.icon = main[0];
    paintIcon(el("primary-icon"));
  }
  el("primary-label").textContent = main[1];
  el("primary").disabled = recordingRequestPending;
  el("finish").disabled = recordingRequestPending;
  el("finish").hidden = !active;
  el("share-last").hidden = active || history.length === 0;
  renderLocation();
  renderHeartRate();
  el("split-unit").textContent = unit === "km" ? "PER KILOMETER" : "PER MILE";
  el("splits-empty").textContent = "Your first split will appear after 1 " + unit + ".";
  renderSplits(session);
  drawMap();
}
function renderHeartRate() {
  if (!heartRateSupported) return;
  const [status, selected, bpm, validUntil] = JSON.parse(android.readHeartRate());
  heartRateDeviceSelected = selected;
  el("heart-rate").hidden = false;
  const button = el("heart-rate-device");
  button.textContent = selected ? "Disconnect" : "Connect device";
  button.disabled = !selected && (recordingRequestPending || Boolean(run && run.state !== "paused"));
  el("bpm").textContent = validUntil > Date.now() && bpm > 0 ? bpm : "—";
  const message = selected || !button.disabled ? status : "Pause the run to connect a device.";
  if (el("heart-rate-status").textContent !== message) el("heart-rate-status").textContent = message;
}
function renderLocation() {
  const label = {
    waiting:"Locating", ready:"Live location", weak:"Low accuracy",
    blocked:"Location off", unavailable:"GPS unavailable", stale:"Last location"
  };
  el("map-badge").textContent = label[locationState].toUpperCase();
  el("enable-location").hidden = locationState !== "blocked";
  el("map-empty").hidden = Boolean(liveLocation);
  el("map-tools").hidden = !liveLocation;
  el("route-key").textContent = run?.points.length ? "Location and run route" : liveLocation ? "Your location" : "GPS";
  const liveFix = liveLocation && (locationState === "ready" || locationState === "weak");
  el("map-place").textContent = liveFix ? "±" + Math.round(liveLocation.accuracy) + " m" : label[locationState];
  const message = locationState === "blocked" ? "Allow location to place yourself on the map."
    : locationState === "weak" ? "Waiting for a more accurate GPS signal."
    : locationState === "unavailable" ? "GPS signal unavailable. Try moving outdoors."
    : "Waiting for your GPS location.";
  if (el("map-message").textContent !== message) el("map-message").textContent = message;
}
function renderSplits(session) {
  const length = unitLength();
  const total = Math.floor((session?.meters ?? 0) / length);
  const revision = [session?.start, total, unit].join("/");
  if (revision === splitRevision) return;
  splitRevision = revision;
  el("splits-empty").hidden = total > 0;
  el("splits-table").hidden = total === 0;
  const body = el("split-body");
  body.replaceChildren();
  let cursor = 0;
  let previousTime = 0;
  for (let split = 1; split <= total; split++) {
    const target = split * length;
    while (session.marks[cursor].meters < target) cursor++;
    const a = session.marks[cursor - 1];
    const b = session.marks[cursor];
    const elapsed = a.elapsed + (b.elapsed - a.elapsed) * (target - a.meters) / (b.meters - a.meters);
    const row = body.insertRow();
    row.insertCell().textContent = split + " " + unit;
    row.insertCell().textContent = clock(elapsed - previousTime, false);
    row.insertCell().textContent = clock(elapsed);
    previousTime = elapsed;
  }
}

function showHistory(visible) {
  el("track-view").hidden = visible;
  el("history-view").hidden = !visible;
  el("track-tab").removeAttribute("aria-current");
  el("history-tab").removeAttribute("aria-current");
  el(visible ? "history-tab" : "track-tab").setAttribute("aria-current", "page");
  if (visible) renderHistory();
  else render();
}
function renderHistory() {
  el("history-empty").hidden = history.length > 0;
  const list = el("history-list");
  list.replaceChildren();
  for (const entry of history) {
    const row = document.createElement("article");
    row.className = "history-entry";
    const info = document.createElement("div");
    const date = document.createElement("strong");
    date.textContent = new Intl.DateTimeFormat(undefined, { dateStyle:"medium", timeStyle:"short" }).format(entry.start);
    const details = document.createElement("p");
    details.textContent = (entry.meters / unitLength()).toFixed(2) + " " + unit + " · " + clock(entry.elapsed);
    info.append(date, details);
    if (entry.healthHeartRate) {
      const heartRate = document.createElement("p");
      const { average, peak } = entry.healthHeartRate;
      heartRate.textContent = average + " BPM avg · " + peak + " BPM peak · Health Connect";
      info.append(heartRate);
    } else if (entry.heartRate?.length) {
      let total = 0;
      let peak = 0;
      for (const [, bpm] of entry.heartRate) {
        total += bpm;
        peak = Math.max(peak, bpm);
      }
      const heartRate = document.createElement("p");
      heartRate.textContent = Math.round(total / entry.heartRate.length) + " BPM avg · " + peak + " BPM peak";
      info.append(heartRate);
    }
    const download = document.createElement("button");
    download.type = "button";
    download.className = "outline";
    download.textContent = "Download GPX";
    download.addEventListener("click", () => downloadGpx(entry));
    const share = document.createElement("button");
    share.type = "button";
    share.className = "outline";
    share.textContent = "Share card";
    share.addEventListener("click", () => showAchievement(entry));
    const actions = document.createElement("div");
    actions.className = "history-actions";
    actions.append(download, share);
    if (healthImportSupported && !entry.heartRate?.length && entry.elapsed > 0) {
      const importButton = document.createElement("button");
      importButton.type = "button";
      importButton.className = "outline";
      importButton.textContent = entry.healthHeartRate ? "Refresh heart rate" : "Import heart rate";
      importButton.disabled = healthImportEntry !== null;
      importButton.addEventListener("click", () => importHeartRate(entry));
      actions.append(importButton);
    }
    row.append(info, actions);
    list.append(row);
  }
}
function heartRateImportWindows(entry) {
  if (entry.activeWindows?.length) return entry.activeWindows;
  const first = entry.points[0]?.t ?? entry.start;
  const last = entry.points.at(-1)?.t ?? first;
  return [[first, Math.max(first + entry.elapsed, last + 1)]];
}
function importHeartRate(entry) {
  if (healthImportEntry) return;
  healthImportEntry = entry;
  el("health-import-status").textContent = "Reading heart rate from Health Connect…";
  renderHistory();
  android.importHeartRate(JSON.stringify(heartRateImportWindows(entry)));
}
window.onHealthConnectResult = ([result, average, peak, samples]) => {
  const entry = healthImportEntry;
  if (!entry) return;
  healthImportEntry = null;
  const messages = {
    empty:"No heart-rate readings found for this run. Sync your watch app with Health Connect, then try again.",
    permission:"Allow Mileline to read heart rate in Health Connect, then try again.",
    unavailable:"Health Connect import is unavailable on this phone.",
    invalid:"This run does not have a valid recording time.",
    retry:"Could not read heart rate from Health Connect. Try again."
  };
  if (result === "saved") {
    const imported = { ...entry, healthHeartRate:{ average, peak, samples } };
    const updated = history.map(item => item === entry ? imported : item);
    if (writeStorage(HISTORY_KEY, updated)) {
      history = updated;
      el("health-import-status").textContent = "Heart rate saved to the run.";
    } else {
      el("health-import-status").textContent = "Could not save heart rate. Device storage may be full.";
    }
  } else {
    el("health-import-status").textContent = messages[result] ?? messages.retry;
  }
  renderHistory();
};
function downloadGpx(entry) {
  const segments = [];
  let index = -1;
  for (const point of entry.points) {
    if (index !== point.segment) {
      index = point.segment;
      segments.push([]);
    }
    segments.at(-1).push('<trkpt lat="' + point.lat + '" lon="' + point.lon + '"><time>' + new Date(point.t).toISOString() + '</time></trkpt>');
  }
  const file = '<?xml version="1.0" encoding="UTF-8"?><gpx version="1.1" creator="Mileline" xmlns="http://www.topografix.com/GPX/1/1"><trk><name>Mileline run</name>' + segments.map(segment => "<trkseg>" + segment.join("") + "</trkseg>").join("") + "</trk></gpx>";
  const filename = "mileline-" + new Date(entry.start).toISOString().slice(0, 10) + ".gpx";
  if (android) {
    android.exportGpx(filename, file);
    return;
  }
  const url = URL.createObjectURL(new Blob([file], { type:"application/gpx+xml" }));
  const link = document.createElement("a");
  link.href = url;
  link.download = filename;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 30000);
}

function updateUnit() {
  const node = el("units");
  node.firstElementChild.classList.toggle("selected", unit === "km");
  node.lastElementChild.classList.toggle("selected", unit === "mi");
  node.setAttribute("aria-label", unit === "km" ? "Switch to miles" : "Switch to kilometers");
  mapRevision = "";
  render();
  if (!el("history-view").hidden) renderHistory();
}

el("primary").addEventListener("click", () => {
  if (recordingRequestPending) return;
  if (!run) start();
  else if (run.state === "paused") resume();
  else pause();
});
el("finish").addEventListener("click", finish);
el("edit-goal").addEventListener("click", openGoalEditor);
el("goal-cancel").addEventListener("click", () => el("goal-dialog").close());
el("goal-form").addEventListener("submit", saveGoal);
el("goal-input").addEventListener("input", event => {
  el("goal-error").textContent = "";
  event.target.removeAttribute("aria-invalid");
});
el("heart-rate-device").addEventListener("click", () => {
  if (!heartRateSupported) return;
  if (heartRateDeviceSelected) android.disconnectHeartRateDevice();
  else android.connectHeartRateDevice();
});
el("enable-location").addEventListener("click", () => {
  if (android) {
    locationState = "waiting";
    android.openLocationSettings();
  } else {
    startWatch();
  }
  render();
});
el("track-tab").addEventListener("click", () => showHistory(false));
el("history-tab").addEventListener("click", () => showHistory(true));
el("units").addEventListener("click", () => {
  unit = unit === "km" ? "mi" : "km";
  writeStorage(UNIT_KEY, unit);
  updateUnit();
});
el("zoom-in").addEventListener("click", () => { zoomDelta = Math.min(5, zoomDelta + 1); drawMap(); });
el("zoom-out").addEventListener("click", () => { zoomDelta = Math.max(-5, zoomDelta - 1); drawMap(); });
el("recenter").addEventListener("click", () => {
  zoomDelta = 0;
  followLocation = !followLocation;
  el("recenter").setAttribute("aria-pressed", String(followLocation));
  drawMap();
});
new ResizeObserver(drawMap).observe(el("map"));
setInterval(() => {
  if (document.hidden) return;
  syncRecording();
  if (liveLocation && (locationState === "ready" || locationState === "weak")
      && Date.now() - liveLocation.t >= STALE_AFTER) {
    locationState = "stale";
    if (run?.state === "running") setGps("GPS signal is stale. Waiting for an updated location.");
    render();
  } else if (run) {
    render();
  } else {
    renderHeartRate();
  }
}, 500);
syncRecording();
updateUnit();
startWatch();
