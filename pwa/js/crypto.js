/* Muse Phone PWA - crypto primitives (port of NoiseSession + PairingCrypto deps). */
'use strict';

const _P = (1n << 255n) - 19n;
const _A24 = 121665n;
const _MASK255 = (1n << 255n) - 1n;

function _mod(a) { const r = a % _P; return r >= 0n ? r : r + _P; }
function _pow(b, e) { let r = 1n; b = _mod(b); while (e > 0n) { if (e & 1n) r = _mod(r * b); b = _mod(b * b); e >>= 1n; } return r; }
function _inv(x) { return _pow(x, _P - 2n); }

/** RFC 7748 X25519. scalar/point are 32-byte little-endian Uint8Arrays. */
function x25519(scalar, point) {
  const k = Uint8Array.from(scalar);
  k[0] &= 248; k[31] &= 127; k[31] |= 64;
  let kb = 0n;
  for (let i = 31; i >= 0; i--) kb = (kb << 8n) | BigInt(k[i]);
  let x1 = 0n;
  for (let i = 31; i >= 0; i--) x1 = (x1 << 8n) | BigInt(point[i]);
  x1 = _mod(x1 & _MASK255);
  let x2 = 1n, z2 = 0n, x3 = x1, z3 = 1n, swap = 0n;
  for (let t = 254; t >= 0; t--) {
    const kt = (kb >> BigInt(t)) & 1n;
    swap ^= kt;
    if (swap) { let tmp = x2; x2 = x3; x3 = tmp; tmp = z2; z2 = z3; z3 = tmp; }
    swap = kt;
    const A = _mod(x2 + z2), AA = _mod(A * A), B = _mod(x2 - z2), BB = _mod(B * B), E = _mod(AA - BB);
    const C = _mod(x3 + z3), D = _mod(x3 - z3), DA = _mod(D * A), CB = _mod(C * B);
    x3 = _mod((DA + CB) * (DA + CB));
    z3 = _mod(x1 * _mod((DA - CB) * (DA - CB)));
    x2 = _mod(AA * BB);
    z2 = _mod(E * (AA + _A24 * E));
  }
  if (swap) { let tmp = x2; x2 = x3; x3 = tmp; tmp = z2; z2 = z3; z3 = tmp; }
  const res = _mod(x2 * _inv(z2));
  const out = new Uint8Array(32);
  let v = res;
  for (let i = 0; i < 32; i++) { out[i] = Number(v & 255n); v >>= 8n; }
  return out;
}

function x25519Base(scalar) { const base = new Uint8Array(32); base[0] = 9; return x25519(scalar, base); }

function generateX25519() {
  const priv = crypto.getRandomValues(new Uint8Array(32));
  return { priv, pub: x25519Base(priv) };
}

const TE = new TextEncoder();
const TD = new TextDecoder();

function u8(...arrays) {
  let len = 0;
  for (const a of arrays) len += a.length;
  const out = new Uint8Array(len);
  let off = 0;
  for (const a of arrays) { out.set(a, off); off += a.length; }
  return out;
}

function eqBytes(a, b) {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a[i] ^ b[i];
  return diff === 0;
}

async function sha256(data) {
  return new Uint8Array(await crypto.subtle.digest('SHA-256', data));
}

async function hmacSha256(key, data) {
  const k = await crypto.subtle.importKey('raw', key, { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
  return new Uint8Array(await crypto.subtle.sign('HMAC', k, data));
}

/** HKDF-SHA256 as used by Noise: extract(salt, ikm) then expand(info = empty). */
async function hkdf(salt, ikm, length) {
  const prk = await hmacSha256(salt, ikm);
  const chunks = [];
  let prev = new Uint8Array(0);
  let i = 1, total = 0;
  while (total < length) {
    prev = await hmacSha256(prk, u8(prev, Uint8Array.of(i)));
    chunks.push(prev);
    total += prev.length;
    i++;
  }
  return u8(...chunks).slice(0, length);
}

/** HKDF with explicit info, used by the BLE pairing key schedule. */
async function hkdfInfo(ikm, salt, info, length) {
  const prk = await hmacSha256(salt, ikm);
  const chunks = [];
  let prev = new Uint8Array(0);
  let i = 1, total = 0;
  while (total < length) {
    prev = await hmacSha256(prk, u8(prev, info, Uint8Array.of(i)));
    chunks.push(prev);
    total += prev.length;
    i++;
  }
  return u8(...chunks).slice(0, length);
}

/** HKDF-Expand only (matches the BLE pairing key schedule's expand step). */
async function expand(key, info, length) {
  const chunks = [];
  let prev = new Uint8Array(0);
  let i = 1, total = 0;
  while (total < length) {
    prev = await hmacSha256(key, u8(prev, info, Uint8Array.of(i)));
    chunks.push(prev);
    total += prev.length;
    i++;
  }
  return u8(...chunks).slice(0, length);
}

async function aesGcmEncrypt(key, nonce, ad, plain) {
  const k = await crypto.subtle.importKey('raw', key, 'AES-GCM', false, ['encrypt']);
  const ct = await crypto.subtle.encrypt({ name: 'AES-GCM', iv: nonce, additionalData: ad }, k, plain);
  return new Uint8Array(ct);
}

async function aesGcmDecrypt(key, nonce, ad, cipher) {
  const k = await crypto.subtle.importKey('raw', key, 'AES-GCM', false, ['decrypt']);
  return new Uint8Array(await crypto.subtle.decrypt({ name: 'AES-GCM', iv: nonce, additionalData: ad }, k, cipher));
}

function randomBigInt63() {
  const b = crypto.getRandomValues(new Uint8Array(8));
  b[0] &= 0x7f;
  let v = 0n;
  for (let i = 7; i >= 0; i--) v = (v << 8n) | BigInt(b[i]);
  return v;
}

function b64urlEncode(bytes) {
  let s = '';
  for (let i = 0; i < bytes.length; i++) s += String.fromCharCode(bytes[i]);
  return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function b64urlDecode(text) {
  if (!text || !/^[A-Za-z0-9_-]+$/.test(text)) throw new Error('invalid base64url');
  const pad = text.length % 4 === 1 ? null : '';
  if (pad === null) throw new Error('invalid base64url');
  const s = text.replace(/-/g, '+').replace(/_/g, '/') + '='.repeat((4 - (text.length % 4)) % 4);
  const bin = atob(s);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

function bytesToBase64(bytes) {
  let s = '';
  for (let i = 0; i < bytes.length; i++) s += String.fromCharCode(bytes[i]);
  return btoa(s);
}

window.MuseCrypto = {
  x25519, x25519Base, generateX25519, sha256, hmacSha256, hkdf, hkdfInfo, expand,
  aesGcmEncrypt, aesGcmDecrypt, randomBigInt63, b64urlEncode, b64urlDecode,
  bytesToBase64, u8, eqBytes, TE, TD,
};
