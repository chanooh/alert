import { RuntimeError } from './rpc.mjs';

const MAX_UINT256=(1n<<256n)-1n;
function validDecimals(decimals) {
  if(!Number.isInteger(decimals) || decimals<0 || decimals>255) throw new RuntimeError('INVALID_DECIMALS','Asset decimals must be an integer from 0 to 255');
}
export function parseUnitsExact(value,decimals) {
  validDecimals(decimals);
  if(typeof value!=='string' || !/^\d+(?:\.\d+)?$/.test(value)) throw new RuntimeError('INVALID_AMOUNT','Amount must be a nonnegative decimal string');
  const [whole,fraction='']=value.split('.');
  if(fraction.length>decimals && /[1-9]/.test(fraction.slice(decimals))) throw new RuntimeError('INVALID_AMOUNT','Amount exceeds asset precision');
  const digits=(whole+fraction.slice(0,decimals).padEnd(decimals,'0')).replace(/^0+/,'') || '0';
  if(digits.length>78) throw new RuntimeError('INVALID_AMOUNT','Amount exceeds uint256');
  const units=BigInt(digits);
  if(units>MAX_UINT256) throw new RuntimeError('INVALID_AMOUNT','Amount exceeds uint256');
  return units;
}
export function formatUnitsExact(value,decimals) {
  validDecimals(decimals);
  const units=BigInt(value);
  if(units<0n || units>MAX_UINT256) throw new RuntimeError('INVALID_AMOUNT','Amount is outside uint256');
  if(decimals===0) return units.toString();
  const digits=units.toString().padStart(decimals+1,'0');
  const fraction=digits.slice(-decimals).replace(/0+$/,'') || '0';
  return `${digits.slice(0,-decimals)}.${fraction}`;
}
export function minimumAfterSlippage(quote,slippageBps) {
  if(typeof quote!=='bigint' || quote<0n || !Number.isInteger(slippageBps) || slippageBps<0 || slippageBps>10000) throw new RuntimeError('INVALID_ARGUMENT','Invalid quote or slippage');
  return (quote*BigInt(10000-slippageBps)+9999n)/10000n;
}
