/* 16 дек: звонки «Друзей» — микрофон (ymic) и воспроизведение с небольшим запасом (yplay). Работает внутри AudioWorklet. */
class YMic extends AudioWorkletProcessor {
  process(inputs, outputs) {
    const ch = inputs[0] && inputs[0][0];
    if (ch && ch.length) this.port.postMessage(ch.slice(0));
    if (outputs[0] && outputs[0][0]) outputs[0][0].fill(0);
    return true;
  }
}
class YPlay extends AudioWorkletProcessor {
  constructor() {
    super();
    this.q = []; this.off = 0; this.n = 0; this.go = false;
    this.port.onmessage = (e) => {
      if (e.data === 'clear') { this.q = []; this.off = 0; this.n = 0; this.go = false; return; }
      this.q.push(e.data); this.n += e.data.length;
      // запас не больше 0,5 с: если сеть отдала пачку разом — старое выбрасываем, чтобы не копилась задержка
      while (this.n > sampleRate * 0.5 && this.q.length > 1) { const d = this.q.shift(); this.n -= d.length - this.off; this.off = 0; }
    };
  }
  process(inputs, outputs) {
    const out = outputs[0][0];
    if (!this.go) { if (this.n < sampleRate * 0.1) { out.fill(0); return true; } this.go = true; }
    let i = 0;
    while (i < out.length && this.q.length) {
      const d = this.q[0], k = Math.min(out.length - i, d.length - this.off);
      out.set(d.subarray(this.off, this.off + k), i); i += k; this.off += k; this.n -= k;
      if (this.off >= d.length) { this.q.shift(); this.off = 0; }
    }
    if (i < out.length) { out.fill(0, i); this.go = false; }   // кончился запас — ждём следующие 0,1 с
    return true;
  }
}
registerProcessor('ymic', YMic);
registerProcessor('yplay', YPlay);
