/* Lightweight self-contained ISO/IEC 18004 QR Code encoder (Versions 1-10, ECC M) for Tizen TV & Browser. */
(function (root) {
  'use strict';

  var GF_EXP = new Array(512);
  var GF_LOG = new Array(256);
  (function initGalois() {
    var x = 1;
    for (var i = 0; i < 255; i++) {
      GF_EXP[i] = x;
      GF_LOG[x] = i;
      x <<= 1;
      if (x & 0x100) x ^= 0x11d;
    }
    for (var j = 255; j < 512; j++) GF_EXP[j] = GF_EXP[j - 255];
  })();

  function gfMul(a, b) {
    return a === 0 || b === 0 ? 0 : GF_EXP[GF_LOG[a] + GF_LOG[b]];
  }

  function rsGeneratorPoly(degree) {
    var poly = [1];
    for (var i = 0; i < degree; i++) {
      var next = new Array(poly.length + 1);
      for (var k = 0; k < next.length; k++) next[k] = 0;
      for (var j = 0; j < poly.length; j++) {
        next[j] ^= poly[j];
        next[j + 1] ^= gfMul(poly[j], GF_EXP[i]);
      }
      poly = next;
    }
    return poly;
  }

  function rsCompute(data, ecLen) {
    var gen = rsGeneratorPoly(ecLen);
    var res = new Array(ecLen);
    for (var i = 0; i < ecLen; i++) res[i] = 0;
    for (var d = 0; d < data.length; d++) {
      var factor = data[d] ^ res[0];
      res.shift();
      res.push(0);
      if (factor !== 0) {
        for (var j = 0; j < ecLen; j++) {
          res[j] ^= gfMul(gen[j + 1], factor);
        }
      }
    }
    return res;
  }

  // Version tables for ECC level M: [totalDataCodewords, ecPerBlock, numBlocks, alignCenters]
  var VERSIONS_M = [
    null,
    [16, 10, 1, []],
    [28, 16, 1, [6, 18]],
    [44, 26, 1, [6, 22]],
    [64, 18, 2, [6, 26]],
    [86, 24, 2, [6, 30]],
    [108, 16, 4, [6, 34]],
    [124, 18, 4, [6, 22, 38]],
    [154, 22, 4, [6, 24, 42]],
    [182, 22, 5, [6, 26, 46]],
    [216, 26, 5, [6, 28, 50]]
  ];

  // Format bits for ECC M (00) + Mask 0..7, precomputed with BCH(15,5) + XOR 0x5412
  var FORMAT_BITS_M = [0x5412, 0x5125, 0x5e7c, 0x5b4b, 0x45f9, 0x40ce, 0x4f97, 0x4aa0];

  function toUtf8Bytes(str) {
    var bytes = [];
    for (var i = 0; i < str.length; i++) {
      var c = str.charCodeAt(i);
      if (c < 0x80) bytes.push(c);
      else if (c < 0x800) {
        bytes.push(0xc0 | (c >> 6), 0x80 | (c & 0x3f));
      } else {
        bytes.push(0xe0 | (c >> 12), 0x80 | ((c >> 6) & 0x3f), 0x80 | (c & 0x3f));
      }
    }
    return bytes;
  }

  function encodeQr(text) {
    var bytes = toUtf8Bytes(String(text || ''));
    var version = 0;
    for (var v = 1; v < VERSIONS_M.length; v++) {
      var capBits = VERSIONS_M[v][0] * 8;
      var lenBits = v < 10 ? 8 : 16;
      if (4 + lenBits + bytes.length * 8 <= capBits) {
        version = v;
        break;
      }
    }
    if (!version) throw new Error('QR payload too long');

    var spec = VERSIONS_M[version];
    var totalDataCw = spec[0];
    var ecPerBlock = spec[1];
    var numBlocks = spec[2];
    var align = spec[3];

    // Build bit stream: Byte mode (0100) + length + payload + terminator + padding
    var bits = [];
    function pushBits(val, len) {
      for (var i = len - 1; i >= 0; i--) bits.push((val >> i) & 1);
    }
    pushBits(0x4, 4);
    pushBits(bytes.length, version < 10 ? 8 : 16);
    for (var i = 0; i < bytes.length; i++) pushBits(bytes[i], 8);
    var maxBits = totalDataCw * 8;
    for (var t = 0; t < 4 && bits.length < maxBits; t++) bits.push(0);
    while (bits.length % 8 !== 0) bits.push(0);
    var padBytes = [0xec, 0x11];
    var pIdx = 0;
    while (bits.length < maxBits) {
      pushBits(padBytes[pIdx % 2], 8);
      pIdx++;
    }

    var dataCw = [];
    for (var b = 0; b < bits.length; b += 8) {
      var val = 0;
      for (var k = 0; k < 8; k++) val = (val << 1) | bits[b + k];
      dataCw.push(val);
    }

    // Split into blocks (handle group1/group2 unequal lengths cleanly)
    var shortLen = Math.floor(totalDataCw / numBlocks);
    var numLong = totalDataCw % numBlocks;
    var numShort = numBlocks - numLong;
    var dataBlocks = [];
    var ecBlocks = [];
    var offset = 0;
    for (var blk = 0; blk < numBlocks; blk++) {
      var len = blk < numShort ? shortLen : shortLen + 1;
      var slice = dataCw.slice(offset, offset + len);
      offset += len;
      dataBlocks.push(slice);
      ecBlocks.push(rsCompute(slice, ecPerBlock));
    }

    // Interleave data + ECC codewords
    var finalCw = [];
    var maxDataLen = shortLen + (numLong > 0 ? 1 : 0);
    for (var c = 0; c < maxDataLen; c++) {
      for (var b1 = 0; b1 < numBlocks; b1++) {
        if (c < dataBlocks[b1].length) finalCw.push(dataBlocks[b1][c]);
      }
    }
    for (var e = 0; e < ecPerBlock; e++) {
      for (var b2 = 0; b2 < numBlocks; b2++) {
        finalCw.push(ecBlocks[b2][e]);
      }
    }

    // Create matrix
    var size = version * 4 + 17;
    var modules = [];
    var isFunc = [];
    for (var r = 0; r < size; r++) {
      modules.push(new Array(size));
      isFunc.push(new Array(size));
      for (var col = 0; col < size; col++) {
        modules[r][col] = false;
        isFunc[r][col] = false;
      }
    }

    function setFunc(x, y, dark) {
      if (x < 0 || y < 0 || x >= size || y >= size) return;
      modules[y][x] = !!dark;
      isFunc[y][x] = true;
    }

    // Finder patterns + separators
    function drawFinder(cx, cy) {
      for (var dy = -4; dy <= 4; dy++) {
        for (var dx = -4; dx <= 4; dx++) {
          var dist = Math.max(Math.abs(dx), Math.abs(dy));
          setFunc(cx + dx, cy + dy, dist !== 2 && dist !== 4);
        }
      }
    }
    drawFinder(3, 3);
    drawFinder(size - 4, 3);
    drawFinder(3, size - 4);

    // Timing patterns
    for (var i2 = 0; i2 < size; i2++) {
      if (!isFunc[6][i2]) setFunc(i2, 6, i2 % 2 === 0);
      if (!isFunc[i2][6]) setFunc(6, i2, i2 % 2 === 0);
    }

    // Alignment patterns
    for (var ai = 0; ai < align.length; ai++) {
      for (var aj = 0; aj < align.length; aj++) {
        var ax = align[ai];
        var ay = align[aj];
        if ((ai === 0 && aj === 0) || (ai === 0 && aj === align.length - 1) || (ai === align.length - 1 && aj === 0)) continue;
        for (var ady = -2; ady <= 2; ady++) {
          for (var adx = -2; adx <= 2; adx++) {
            setFunc(ax + adx, ay + ady, Math.max(Math.abs(adx), Math.abs(ady)) !== 1);
          }
        }
      }
    }

    // Reserve format areas + dark module
    for (var f = 0; f <= 8; f++) {
      if (!isFunc[8][f]) setFunc(f, 8, false);
      if (!isFunc[f][8]) setFunc(8, f, false);
    }
    for (var f2 = 0; f2 < 8; f2++) {
      setFunc(size - 1 - f2, 8, false);
      setFunc(8, size - 1 - f2, false);
    }
    setFunc(8, size - 8, true);

    // Version info for v >= 7
    if (version >= 7) {
      var rem = version;
      for (var vi = 0; vi < 12; vi++) rem = (rem << 1) ^ ((rem >> 11) * 0x1f25);
      var vbits = (version << 12) | rem;
      for (var bit = 0; bit < 18; bit++) {
        var dark = ((vbits >> bit) & 1) !== 0;
        var a = size - 11 + (bit % 3);
        var b3 = Math.floor(bit / 3);
        setFunc(a, b3, dark);
        setFunc(b3, a, dark);
      }
    }

    // Place data bits in zigzag
    var bitIdx = 0;
    var totalBits = finalCw.length * 8;
    for (var right = size - 1; right >= 1; right -= 2) {
      if (right === 6) right = 5;
      for (var vert = 0; vert < size; vert++) {
        var y = (((right + 1) & 2) === 0) ? (size - 1 - vert) : vert;
        for (var j2 = 0; j2 < 2; j2++) {
          var x = right - j2;
          if (!isFunc[y][x]) {
            var bitVal = false;
            if (bitIdx < totalBits) {
              bitVal = ((finalCw[bitIdx >> 3] >> (7 - (bitIdx & 7))) & 1) !== 0;
            }
            modules[y][x] = bitVal;
            bitIdx++;
          }
        }
      }
    }

    // Apply Mask 0 ((x + y) % 2 == 0) — simple, universal, and reliable for URL payloads
    var mask = 0;
    for (var my = 0; my < size; my++) {
      for (var mx = 0; mx < size; mx++) {
        if (!isFunc[my][mx] && ((mx + my) % 2 === 0)) {
          modules[my][mx] = !modules[my][mx];
        }
      }
    }

    // Write format info bits for ECC M + Mask 0
    var fb = FORMAT_BITS_M[mask];
    for (var fi = 0; fi <= 5; fi++) modules[8][fi] = ((fb >> fi) & 1) !== 0;
    modules[8][7] = ((fb >> 6) & 1) !== 0;
    modules[8][8] = ((fb >> 7) & 1) !== 0;
    modules[7][8] = ((fb >> 8) & 1) !== 0;
    for (var fj = 9; fj < 15; fj++) modules[14 - fj][8] = ((fb >> fj) & 1) !== 0;
    for (var fk = 0; fk < 8; fk++) modules[8][size - 1 - fk] = ((fb >> fk) & 1) !== 0;
    for (var fl = 8; fl < 15; fl++) modules[size - 15 + fl][8] = ((fb >> fl) & 1) !== 0;
    modules[size - 8][8] = true;

    return { size: size, modules: modules };
  }

  function renderSvg(text, pixelSize) {
    var qr = encodeQr(text);
    var quiet = 3;
    var dim = qr.size + quiet * 2;
    var s = pixelSize || 220;
    var rects = [];
    for (var y = 0; y < qr.size; y++) {
      for (var x = 0; x < qr.size; x++) {
        if (qr.modules[y][x]) {
          rects.push('<rect x="' + (x + quiet) + '" y="' + (y + quiet) + '" width="1.05" height="1.05" fill="#000"/>');
        }
      }
    }
    return '<svg xmlns="http://www.w3.org/2000/svg" width="' + s + '" height="' + s + '" viewBox="0 0 ' + dim + ' ' + dim + '" shape-rendering="crispEdges">' +
      '<rect width="' + dim + '" height="' + dim + '" rx="2" fill="#fff"/>' +
      rects.join('') +
      '</svg>';
  }

  var api = { encode: encodeQr, renderSvg: renderSvg };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.MonCloudiQR = api;
})(typeof window !== 'undefined' ? window : globalThis);
