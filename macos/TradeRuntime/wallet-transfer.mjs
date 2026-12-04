import { createCipheriv, createDecipheriv, pbkdf2 as derive, randomBytes } from 'node:crypto';
import { promisify } from 'node:util';

const pbkdf2 = promisify(derive);
const ITERATIONS = 600000;
const AAD = Buffer.from('alert-wallet-export:v1:evm', 'utf8');
const ORDER = BigInt('0xfffffffffffffffffffffffffffffffebaaedce6af48a03bbfd25e8cd0364141');

function checkPrivateKey(bytes) {
  if (!Buffer.isBuffer(bytes) || bytes.length !== 32) throw new Error('Invalid EVM key');
  const n = BigInt(`0x${bytes.toString('hex')}`);
  if (n === 0n || n >= ORDER) throw new Error('Invalid EVM key');
}

function decode(value, length) {
  if (typeof value !== 'string' || !/^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$/.test(value)) throw new Error('Invalid wallet export');
  const bytes = Buffer.from(value, 'base64');
  if (bytes.length !== length || bytes.toString('base64') !== value) throw new Error('Invalid wallet export');
  return bytes;
}

function passwordBytes(password) {
  if (typeof password !== 'string' || password.length === 0 || password.length > 1024) throw new Error('Invalid export password');
  return Buffer.from(password, 'utf8');
}

export async function encryptWalletTransfer(privateKey, password) {
  checkPrivateKey(privateKey);
  const pass = passwordBytes(password);
  const salt = randomBytes(16);
  const iv = randomBytes(12);
  let key;
  try {
    key = await pbkdf2(pass, salt, ITERATIONS, 32, 'sha256');
    const cipher = createCipheriv('aes-256-gcm', key, iv);
    cipher.setAAD(AAD);
    const ciphertext = Buffer.concat([cipher.update(privateKey), cipher.final(), cipher.getAuthTag()]);
    return { version: 1, kind: 'evm', kdf: 'pbkdf2-sha256', iterations: ITERATIONS, salt: salt.toString('base64'), iv: iv.toString('base64'), ciphertext: ciphertext.toString('base64') };
  } finally { pass.fill(0); key?.fill(0); }
}

export async function decryptWalletTransfer(envelope, password) {
  if (!envelope || envelope.version !== 1 || envelope.kind !== 'evm' || envelope.kdf !== 'pbkdf2-sha256' || envelope.iterations !== ITERATIONS) throw new Error('Unsupported wallet export');
  const salt = decode(envelope.salt, 16), iv = decode(envelope.iv, 12), ciphertext = decode(envelope.ciphertext, 48);
  const pass = passwordBytes(password);
  let key;
  try {
    key = await pbkdf2(pass, salt, ITERATIONS, 32, 'sha256');
    const cipher = createDecipheriv('aes-256-gcm', key, iv);
    cipher.setAAD(AAD);
    cipher.setAuthTag(ciphertext.subarray(32));
    const result = Buffer.concat([cipher.update(ciphertext.subarray(0, 32)), cipher.final()]);
    checkPrivateKey(result);
    return result;
  } catch { throw new Error('Wallet export could not be decrypted'); }
  finally { pass.fill(0); key?.fill(0); }
}
