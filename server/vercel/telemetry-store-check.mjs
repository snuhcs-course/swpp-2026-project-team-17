// Uses an isolated synthetic namespace, never production metric keys.
import assert from 'node:assert/strict';
import {randomUUID} from 'node:crypto';
import {redis,ingestScript} from './telemetry.mjs';
process.loadEnvFile('.vercel/.env.production.local');
const prefix=`nt:health:test:${randomUUID()}`;
const script=ingestScript.replaceAll('nt:health',prefix);
const id='12345678-1234-1234-1234-123456789abc',identity='synthetic';
const day='2026-11-30', build=66,started=1800000000000;
const q=`${prefix}:q`,metric=`${prefix}:d:${day}:${build}`;
const keys=[q,metric,`${prefix}:s:${identity}:${id}`,`${prefix}:m:${identity}:${id}`,`${prefix}:days:${day}`];
const submit=(anr,extra={})=>redis(['EVAL',script,1,q,JSON.stringify([{id,day,build,started,anr,...extra}]),identity]);
try {
 assert.equal(await submit(false),1);assert.equal(await submit(false),1);
 assert.deepEqual(await redis(['HMGET',metric,'sessions','anrs']),['1',null]);
 assert.equal(await submit(true),1);assert.equal(await submit(true),1);assert.equal(await submit(false),1);
 assert.deepEqual(await redis(['HMGET',metric,'sessions','anrs']),['1','1']);
 assert.equal(await submit(true,{build:67}),-2);
 console.log('PASS: real Redis atomic duplicate/update/no-downgrade/metadata-conflict checks (synthetic namespace).');
} finally {assert(keys.every(k=>k.startsWith(prefix+':')));await redis(['DEL',...keys]);}
