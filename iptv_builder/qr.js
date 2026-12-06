// Minimal zero-dependency QR Code (Byte mode, ECC Level L, versions 1-10) -> SVG element.
const iptvQrSvg = (() => {
  const EXP = new Uint8Array(512), LOG = new Uint8Array(256);
  for (let i = 0, x = 1; i < 255; i++) {
    EXP[i] = x; LOG[x] = i; x <<= 1; if (x & 256) x ^= 0x11d;
  }
  for (let i = 255; i < 512; i++) EXP[i] = EXP[i - 255];
  const mul = (a, b) => (a && b ? EXP[LOG[a] + LOG[b]] : 0);
  const polyMul = (a, b) => {
    const out = new Uint8Array(a.length + b.length - 1);
    for (let i = 0; i < a.length; i++) for (let j = 0; j < b.length; j++) out[i + j] ^= mul(a[i], b[j]);
    return out;
  };
  const rsGen = (n) => {
    let g = new Uint8Array([1]);
    for (let i = 0; i < n; i++) g = polyMul(g, new Uint8Array([1, EXP[i]]));
    return g;
  };
  const rsEncode = (data, ecLen) => {
    const gen = rsGen(ecLen), out = new Uint8Array(data.length + ecLen);
    out.set(data);
    for (let i = 0; i < data.length; i++) {
      const f = out[i];
      if (f) for (let j = 0; j < gen.length; j++) out[i + j] ^= mul(gen[j], f);
    }
    return out.slice(data.length);
  };
  // [ver, totalDataCW, ecPerBlock, [[blocks, dataCW]...], alignCenters] (ECC Level L)
  const SPECS = [
    null,
    [1, 19, 7, [[1, 19]], []],
    [2, 34, 10, [[1, 34]], [6, 18]],
    [3, 55, 15, [[1, 55]], [6, 22]],
    [4, 80, 20, [[1, 80]], [6, 26]],
    [5, 108, 26, [[1, 108]], [6, 30]],
    [6, 136, 18, [[2, 68]], [6, 34]],
    [7, 156, 20, [[2, 78]], [6, 22, 38]],
    [8, 194, 24, [[2, 97]], [6, 24, 42]],
    [9, 232, 30, [[2, 116]], [6, 26, 46]],
    [10, 274, 18, [[2, 68], [2, 69]], [6, 28, 50]],
  ];
  const VER_BITS = {7: 0x07c94, 8: 0x085bc, 9: 0x09a99, 10: 0x0a4d3};
  // Format string for ECC L (01), mask 0 (000) -> 0x77c4
  const FMT_L_M0 = 0x77c4;
  const utf8Bytes = (str) => {
    const out = [];
    const esc = encodeURIComponent(String(str || ''));
    for (let i = 0; i < esc.length; i++) {
      if (esc[i] === '%' && i + 2 < esc.length) {
        out.push(parseInt(esc.slice(i + 1, i + 3), 16));
        i += 2;
      } else {
        out.push(esc.charCodeAt(i));
      }
    }
    return new Uint8Array(out);
  };
  return function makeQrSvg(text, sizePx) {
    const bytes = utf8Bytes(text);
    let spec = null;
    for (let v = 1; v < SPECS.length; v++) {
      const cap = SPECS[v][1] - (v <= 9 ? 2 : 3);
      if (bytes.length <= cap) { spec = SPECS[v]; break; }
    }
    if (!spec) return null;
    const [ver, totalData, ecLen, groups, align] = spec;
    const bits = [];
    const push = (val, len) => { for (let i = len - 1; i >= 0; i--) bits.push((val >> i) & 1); };
    push(0b0100, 4);
    push(bytes.length, ver <= 9 ? 8 : 16);
    for (const b of bytes) push(b, 8);
    push(0, Math.min(4, totalData * 8 - bits.length));
    while (bits.length % 8) bits.push(0);
    const data = new Uint8Array(totalData);
    for (let i = 0; i < bits.length; i += 8) {
      let v = 0; for (let j = 0; j < 8; j++) v = (v << 1) | bits[i + j];
      data[i >> 3] = v;
    }
    for (let i = bits.length >> 3, p = 0; i < totalData; i++, p ^= 1) data[i] = p ? 0x11 : 0xec;
    const dBlocks = [], eBlocks = [];
    let off = 0;
    for (const [cnt, len] of groups) {
      for (let k = 0; k < cnt; k++) {
        const blk = data.slice(off, off + len); off += len;
        dBlocks.push(blk); eBlocks.push(rsEncode(blk, ecLen));
      }
    }
    const stream = [];
    const maxD = Math.max(...dBlocks.map(b => b.length));
    for (let i = 0; i < maxD; i++) for (const b of dBlocks) if (i < b.length) stream.push(b[i]);
    for (let i = 0; i < ecLen; i++) for (const b of eBlocks) stream.push(b[i]);
    const n = ver * 4 + 17;
    const mod = Array.from({length: n}, () => new Int8Array(n)); // 0 empty, 1 dark, -1 light
    const set = (r, c, dark) => { if (r >= 0 && r < n && c >= 0 && c < n) mod[r][c] = dark ? 1 : -1; };
    const finder = (r0, c0) => {
      for (let r = -1; r <= 7; r++) for (let c = -1; c <= 7; c++) {
        const on = r >= 0 && r <= 6 && c >= 0 && c <= 6 && (r === 0 || r === 6 || c === 0 || c === 6 || (r >= 2 && r <= 4 && c >= 2 && c <= 4));
        set(r0 + r, c0 + c, on);
      }
    };
    finder(0, 0); finder(0, n - 7); finder(n - 7, 0);
    for (let i = 8; i < n - 8; i++) { set(6, i, i % 2 === 0); set(i, 6, i % 2 === 0); }
    for (const r of align) for (const c of align) {
      if (mod[r][c] !== 0) continue;
      for (let dr = -2; dr <= 2; dr++) for (let dc = -2; dc <= 2; dc++) {
        set(r + dr, c + dc, Math.max(Math.abs(dr), Math.abs(dc)) !== 1);
      }
    }
    set(n - 8, 8, true);
    for (let i = 0; i <= 5; i++) { set(8, i, ((FMT_L_M0 >> (14 - i)) & 1) === 1); set(n - 1 - i, 8, ((FMT_L_M0 >> (14 - i)) & 1) === 1); }
    set(8, 7, ((FMT_L_M0 >> 8) & 1) === 1); set(n - 7, 8, ((FMT_L_M0 >> 8) & 1) === 1);
    set(8, 8, ((FMT_L_M0 >> 7) & 1) === 1); set(8, n - 8, ((FMT_L_M0 >> 7) & 1) === 1);
    set(7, 8, ((FMT_L_M0 >> 6) & 1) === 1); set(8, n - 7, ((FMT_L_M0 >> 6) & 1) === 1);
    for (let i = 0; i < 6; i++) { set(5 - i, 8, ((FMT_L_M0 >> (5 - i)) & 1) === 1); set(8, n - 6 + i, ((FMT_L_M0 >> (5 - i)) & 1) === 1); }
    if (VER_BITS[ver]) {
      const vb = VER_BITS[ver];
      for (let i = 0; i < 18; i++) {
        const bit = ((vb >> i) & 1) === 1;
        set(Math.floor(i / 3), n - 11 + (i % 3), bit);
        set(n - 11 + (i % 3), Math.floor(i / 3), bit);
      }
    }
    let bi = 0;
    const totalBits = stream.length * 8;
    for (let col = n - 1; col > 0; col -= 2) {
      if (col === 6) col--;
      const up = (((col > 6 ? n - 1 - col : n - 2 - col) >> 1) % 2) === 0;
      for (let step = 0; step < n; step++) {
        const row = up ? n - 1 - step : step;
        for (let dc = 0; dc < 2; dc++) {
          const c = col - dc;
          if (mod[row][c] !== 0) continue;
          const raw = bi < totalBits ? ((stream[bi >> 3] >> (7 - (bi & 7))) & 1) : 0;
          bi++;
          const masked = raw ^ (((row + c) & 1) === 0 ? 1 : 0);
          mod[row][c] = masked ? 1 : -1;
        }
      }
    }
    const quiet = 4, full = n + quiet * 2;
    let d = '';
    for (let r = 0; r < n; r++) for (let c = 0; c < n; c++) if (mod[r][c] === 1) d += `M${c + quiet},${r + quiet}h1v1h-1z`;
    const ns = 'http://www.w3.org/2000/svg';
    const svg = document.createElementNS(ns, 'svg');
    svg.setAttribute('viewBox', `0 0 ${full} ${full}`);
    svg.setAttribute('width', String(sizePx || 220));
    svg.setAttribute('height', String(sizePx || 220));
    svg.setAttribute('role', 'img');
    svg.setAttribute('aria-label', 'QR code');
    const bg = document.createElementNS(ns, 'rect');
    bg.setAttribute('width', String(full)); bg.setAttribute('height', String(full)); bg.setAttribute('fill', '#ffffff');
    const path = document.createElementNS(ns, 'path');
    path.setAttribute('d', d); path.setAttribute('fill', '#000000');
    svg.append(bg, path);
    return svg;
  };
})();
