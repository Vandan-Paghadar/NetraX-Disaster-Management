/**
 * Disaster Monitoring & Severity Assessment System
 * Dashboard Client Script
 * Handles real-time polling (500ms), canvas telemetry charting,
 * Web Audio emergency tone generation, serial connection, and test scenarios.
 */

// Global State
let soundEnabled = true;
let audioCtx = null;
let lastAlertSoundTime = 0;

// DOM Elements
const clockDisplay = document.getElementById('clock-display');
const connectionDot = document.getElementById('connection-dot');
const connectionText = document.getElementById('connection-status-text');
const btnToggleSound = document.getElementById('btn-toggle-sound');

// Master Threat Banner Elements
const masterBanner = document.getElementById('master-banner');
const bannerStatus = document.getElementById('banner-status');
const activeHazardValue = document.getElementById('active-hazard-value');
const sopQuickList = document.getElementById('sop-quick-list');

// Metric Readout Elements
const pillEarthquake = document.getElementById('pill-earthquake');
const valEqMag = document.getElementById('val-eq-mag');
const valGyroMag = document.getElementById('val-gyro-mag');
const valAx = document.getElementById('val-ax');
const valAy = document.getElementById('val-ay');
const valAz = document.getElementById('val-az');
const eqSubstatus = document.getElementById('eq-substatus');

const pillFlood = document.getElementById('pill-flood');
const valWaterRaw = document.getElementById('val-water-raw');
const valWaterPct = document.getElementById('val-water-pct');
const waterBarFill = document.getElementById('water-bar-fill');
const floodSubstatus = document.getElementById('flood-substatus');

const pillFire = document.getElementById('pill-fire');
const valGasRaw = document.getElementById('val-gas-raw');
const valGasPct = document.getElementById('val-gas-pct');
const gasBarFill = document.getElementById('gas-bar-fill');
const gasSubstatus = document.getElementById('gas-substatus');

// Controls & Table
const selectPorts = document.getElementById('select-com-ports');
const btnRefreshPorts = document.getElementById('btn-refresh-ports');
const btnConnectPort = document.getElementById('btn-connect-port');
const btnDisconnectPort = document.getElementById('btn-disconnect-port');
const portStatusMsg = document.getElementById('port-status-msg');
const btnClearAlerts = document.getElementById('btn-clear-alerts');
const alertTableBody = document.getElementById('alert-table-body');
const telemetryCanvas = document.getElementById('telemetryCanvas');
const canvasCtx = telemetryCanvas ? telemetryCanvas.getContext('2d') : null;

// ==========================================
// 1. DIGITAL CLOCK
// ==========================================
function updateClock() {
    const now = new Date();
    clockDisplay.textContent = now.toLocaleTimeString('en-US', { hour12: false });
}
setInterval(updateClock, 1000);
updateClock();

// ==========================================
// 2. SYNTHETIC AUDIO ALERT (WEB AUDIO API)
// ==========================================
function initAudio() {
    if (!audioCtx) {
        const AudioContextClass = window.AudioContext || window.webkitAudioContext;
        if (AudioContextClass) {
            audioCtx = new AudioContextClass();
        }
    }
    if (audioCtx && audioCtx.state === 'suspended') {
        audioCtx.resume();
    }
}

function playAlarmTone(isCritical = false) {
    if (!soundEnabled) return;
    initAudio();
    if (!audioCtx) return;

    const now = Date.now();
    if (now - lastAlertSoundTime < 2000) return;
    lastAlertSoundTime = now;

    try {
        const osc = audioCtx.createOscillator();
        const gain = audioCtx.createGain();

        osc.type = isCritical ? 'square' : 'sine';
        const startFreq = isCritical ? 800 : 520;
        const endFreq = isCritical ? 400 : 650;

        osc.frequency.setValueAtTime(startFreq, audioCtx.currentTime);
        osc.frequency.exponentialRampToValueAtTime(endFreq, audioCtx.currentTime + 0.3);

        gain.gain.setValueAtTime(0.08, audioCtx.currentTime);
        gain.gain.exponentialRampToValueAtTime(0.001, audioCtx.currentTime + 0.35);

        osc.connect(gain);
        gain.connect(audioCtx.destination);

        osc.start();
        osc.stop(audioCtx.currentTime + 0.36);
    } catch (e) {
        console.warn('Audio error:', e);
    }
}

btnToggleSound.addEventListener('click', () => {
    initAudio();
    soundEnabled = !soundEnabled;
    btnToggleSound.textContent = soundEnabled ? 'Alarm Audio: On' : 'Alarm Audio: Off';
});

// ==========================================
// 3. TELEMETRY TIME SERIES CHART
// ==========================================
function drawTelemetryChart(history) {
    if (!canvasCtx || !history || !history.timestamps) return;

    const w = telemetryCanvas.width;
    const h = telemetryCanvas.height;
    const padL = 45, padR = 20, padT = 20, padB = 30;
    const graphW = w - padL - padR;
    const graphH = h - padT - padB;

    // Clear background
    canvasCtx.fillStyle = '#ffffff';
    canvasCtx.fillRect(0, 0, w, h);

    // Grid lines & Axis labels
    canvasCtx.strokeStyle = '#f1f5f9';
    canvasCtx.lineWidth = 1;
    for (let i = 0; i <= 4; i++) {
        const y = padT + (graphH / 4) * i;
        canvasCtx.beginPath();
        canvasCtx.moveTo(padL, y);
        canvasCtx.lineTo(w - padR, y);
        canvasCtx.stroke();

        canvasCtx.fillStyle = '#94a3b8';
        canvasCtx.font = '11px "Work Sans", sans-serif';
        canvasCtx.textAlign = 'right';
        const valLabel = Math.round(1000 - i * 250);
        canvasCtx.fillText(valLabel, padL - 8, y + 4);
    }

    const n = history.timestamps.length;
    if (n < 2) return;

    function plotSeries(dataArray, color, maxScale = 1000) {
        canvasCtx.strokeStyle = color;
        canvasCtx.lineWidth = 1.75;
        canvasCtx.beginPath();

        for (let i = 0; i < n; i++) {
            const x = padL + (i / (n - 1)) * graphW;
            const clampedVal = Math.min(maxScale, Math.max(0, dataArray[i] || 0));
            const y = padT + graphH - (clampedVal / maxScale) * graphH;

            if (i === 0) canvasCtx.moveTo(x, y);
            else canvasCtx.lineTo(x, y);
        }
        canvasCtx.stroke();
    }

    // 1. Vibration (scaled 0-5000 to 0-1000)
    const scaledVib = history.eq_magnitude.map(v => (v / 5000) * 1000);
    plotSeries(scaledVib, '#d97706');

    // 2. Water Level (0-1023)
    plotSeries(history.water_level, '#0284c7');

    // 3. Gas / Smoke (0-1023)
    plotSeries(history.gas_level, '#b91c1c');
}

// ==========================================
// 4. UI STATE UPDATE
// ==========================================
function updateTag(element, level, text) {
    element.className = 'status-tag';
    if (level === 3) element.classList.add('tag-critical');
    else if (level === 2) element.classList.add('tag-warning');
    else if (level === 1) element.classList.add('tag-advisory');
    element.textContent = text;
}

function updateDashboard(data) {
    const t = data.telemetry;
    const s = data.severity;
    const conn = data.connection;

    // Connection indicator
    connectionDot.className = 'indicator-dot';
    if (conn.mode === 'serial' && conn.connected) {
        connectionDot.classList.add('online');
        connectionText.textContent = `Hardware Linked (${conn.port})`;
        portStatusMsg.textContent = `Connected to ${conn.port} at ${conn.baudrate} baud.`;
    } else if (conn.mode === 'simulation') {
        connectionDot.classList.add('simulation');
        connectionText.textContent = `Simulation Mode (${conn.scenario})`;
        portStatusMsg.textContent = `Virtual test stream active: ${conn.scenario}.`;
    } else {
        connectionDot.classList.add('error');
        connectionText.textContent = 'Serial Link Offline';
        portStatusMsg.textContent = conn.last_error ? `Port Error: ${conn.last_error}` : 'No hardware port connected.';
    }

    // Master Advisory Panel
    masterBanner.className = 'advisory-panel';
    if (s.overall_level === 3) masterBanner.classList.add('panel-critical');
    else if (s.overall_level === 2) masterBanner.classList.add('panel-warning');
    else if (s.overall_level === 1) masterBanner.classList.add('panel-advisory');

    bannerStatus.textContent = s.overall_status;
    activeHazardValue.textContent = s.primary_hazard;

    // Guidance text lines
    sopQuickList.innerHTML = '';
    (s.guidance || []).forEach(line => {
        const p = document.createElement('p');
        p.className = 'guidance-line';
        p.textContent = line;
        sopQuickList.appendChild(p);
    });

    if (s.alert_sound) {
        playAlarmTone(s.overall_level === 3);
    }

    // Seismic Card
    const eq = s.earthquake;
    valEqMag.textContent = eq.magnitude;
    valGyroMag.textContent = eq.gyro_mag;
    valAx.textContent = t.ax;
    valAy.textContent = t.ay;
    valAz.textContent = t.az;
    updateTag(pillEarthquake, eq.level, eq.status);
    eqSubstatus.textContent = t.mpu_connected
        ? `MPU-6050 active. Vibration magnitude: ${eq.magnitude} | Gyroscope: ${eq.gyro_mag}`
        : 'MPU-6050 offline or unacknowledged on I2C bus (0x68).';

    // Flood Card
    const fl = s.flood;
    valWaterRaw.textContent = fl.level_value;
    valWaterPct.textContent = `${fl.percentage}%`;
    waterBarFill.style.width = `${fl.percentage}%`;
    updateTag(pillFlood, fl.level, fl.status);
    floodSubstatus.textContent = `A0 Channel: ${fl.level_value} ADC counts (${fl.percentage}% submerged).`;

    // Fire / Gas Card
    const fg = s.fire_gas;
    valGasRaw.textContent = fg.gas_value;
    valGasPct.textContent = `${fg.percentage}%`;
    gasBarFill.style.width = `${fg.percentage}%`;
    updateTag(pillFire, fg.level, fg.status);
    gasSubstatus.textContent = `A1 Channel: ${fg.gas_value} ADC counts (${fg.percentage}% concentration).`;

    // Time series chart
    if (data.history) {
        drawTelemetryChart(data.history);
    }

    // Incident Table
    updateAlertTable(data.alerts);
}

function updateAlertTable(alerts) {
    if (!alerts || alerts.length === 0) {
        alertTableBody.innerHTML = `<tr><td colspan="4" class="empty-row">No incidents logged. System operating within baseline thresholds.</td></tr>`;
        return;
    }

    let rowsHtml = '';
    alerts.forEach(a => {
        let badgeClass = 'tag-normal';
        if (a.level === 3) badgeClass = 'tag-critical';
        else if (a.level === 2) badgeClass = 'tag-warning';
        else if (a.level === 1) badgeClass = 'tag-advisory';

        rowsHtml += `
            <tr>
                <td><strong>${a.timestamp}</strong></td>
                <td><span class="status-tag ${badgeClass}">${a.status}</span></td>
                <td>${a.hazard}</td>
                <td>${a.details}</td>
            </tr>
        `;
    });
    alertTableBody.innerHTML = rowsHtml;
}

// ==========================================
// 5. POLLING LOOP
// ==========================================
async function pollTelemetry() {
    try {
        const res = await fetch('/api/data');
        if (res.ok) {
            const data = await res.json();
            updateDashboard(data);
        }
    } catch (err) {
        console.warn('Telemetry poll error:', err);
    } finally {
        setTimeout(pollTelemetry, 500);
    }
}

// ==========================================
// 6. SERIAL COM MANAGEMENT
// ==========================================
async function loadAvailablePorts() {
    try {
        const res = await fetch('/api/ports');
        const json = await res.json();
        selectPorts.innerHTML = '';

        if (json.ports && json.ports.length > 0) {
            json.ports.forEach(p => {
                const opt = document.createElement('option');
                opt.value = p.device;
                opt.textContent = `${p.device} (${p.description})`;
                selectPorts.appendChild(opt);
            });
        } else {
            const opt = document.createElement('option');
            opt.value = '';
            opt.textContent = 'No serial ports detected';
            selectPorts.appendChild(opt);
        }
    } catch (e) {
        selectPorts.innerHTML = '<option value="">Error scanning ports</option>';
    }
}

btnRefreshPorts.addEventListener('click', loadAvailablePorts);

btnConnectPort.addEventListener('click', async () => {
    const port = selectPorts.value;
    if (!port) {
        alert('Select a valid COM port.');
        return;
    }
    portStatusMsg.textContent = `Connecting to ${port}...`;
    try {
        const res = await fetch('/api/connect', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ port: port, baudrate: 115200 })
        });
        const json = await res.json();
        if (json.success) {
            portStatusMsg.textContent = json.message;
        } else {
            alert('Connection failed: ' + json.error);
        }
    } catch (e) {
        alert('Connection request failed: ' + e);
    }
});

btnDisconnectPort.addEventListener('click', async () => {
    try {
        await fetch('/api/disconnect', { method: 'POST' });
        portStatusMsg.textContent = 'Disconnected from serial port.';
    } catch (e) {
        alert('Disconnect request failed: ' + e);
    }
});

// ==========================================
// 7. SIMULATION SCENARIO BUTTONS
// ==========================================
document.querySelectorAll('.btn-sim').forEach(btn => {
    btn.addEventListener('click', async () => {
        const scenario = btn.getAttribute('data-scenario');
        try {
            await fetch('/api/simulate', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ enabled: true, scenario: scenario })
            });
        } catch (e) {
            console.error('Simulation error:', e);
        }
    });
});

btnClearAlerts.addEventListener('click', async () => {
    try {
        await fetch('/api/clear_alerts', { method: 'POST' });
        alertTableBody.innerHTML = `<tr><td colspan="4" class="empty-row">Log cleared.</td></tr>`;
    } catch (e) {
        console.error('Clear log error:', e);
    }
});

// ==========================================
// INITIALIZATION
// ==========================================
window.addEventListener('DOMContentLoaded', () => {
    loadAvailablePorts();
    pollTelemetry();
});
