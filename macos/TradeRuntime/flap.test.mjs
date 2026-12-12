import test from 'node:test';
import assert from 'node:assert/strict';
import { getAddress } from 'ethers';
import { PORTALS, flap, flapPlan } from './flap.mjs';

test('X Layer portal is a complete address and identifies its buy event', () => {
  for (const portal of Object.values(PORTALS)) assert.doesNotThrow(() => getAddress(portal));
  const token='0x'+'11'.repeat(20), buyer='0x'+'22'.repeat(20);
  const event=flap.encodeEventLog(flap.getEvent('TokenBought'),[1,token,buyer,100,10,0,1]);
  const plan=flapPlan({chainId:196,logs:[{address:PORTALS[196],...event}],token,from:buyer,
    transfers:new Map([[token,100n]]),value:10n});
  assert.equal(plan.to,PORTALS[196]);
  assert.equal(plan.payment.kind,'native');
});
