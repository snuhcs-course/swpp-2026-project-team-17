import test from 'node:test';
import assert from 'node:assert/strict';
import {generateKeyPairSync,sign} from 'node:crypto';
import {canonical,verifyProof} from './installation-auth.mjs';
import {validateSessions,summarize,ingest,report} from './telemetry.mjs';
const now=1800000000000;
const sample={id:'12345678-1234-1234-1234-123456789abc',started:now-1000,build:66,anr:false};
test('no data is unknown, and exactly 1 percent does not pass',()=>{
 assert.equal(summarize('d',66,0,0).observed_target_met,null);
 assert.equal(summarize('d',66,100,1).observed_target_met,false);
 assert.equal(summarize('d',66,101,1).observed_target_met,true);
});
test('reject duplicates, old/future samples and private extra fields',()=>{
 for(const sessions of [[sample,sample],[{...sample,started:now-31*86400000}],[{...sample,started:now+120000}],[{...sample,text:'private'}]]) assert.throws(()=>validateSessions({sessions},now));
 assert.equal(validateSessions({sessions:[sample]},now).length,1);
});
test('telemetry proof is endpoint-bound and authenticated before storing',async()=>{
 const {publicKey,privateKey}=generateKeyPairSync('ec',{namedCurve:'prime256v1'});
 const raw=Buffer.from(JSON.stringify({sessions:[sample]}));
 const time=String(now),nonce='a'.repeat(32);
 const headers={'x-notouch-key':publicKey.export({type:'spki',format:'der'}).toString('base64url'),'x-notouch-time':time,'x-notouch-nonce':nonce,
 'x-notouch-signature':sign('sha256',Buffer.from(canonical(time,nonce,raw,'/v1/telemetry/sessions')),privateKey).toString('base64url')};
 assert.throws(()=>verifyProof(headers,raw,now));
 let calls=0;
 const env={KV_REST_API_URL:'https://test.example',KV_REST_API_TOKEN:'test'};
 const fetcher=async(url,options)=>{calls++;const command=JSON.parse(options.body);assert.equal(command[0],'EVAL');return {ok:true,json:async()=>({result:1})};};
 assert.deepEqual(await ingest(raw,headers,env,fetcher,now),{accepted:1});
 await assert.rejects(ingest(raw,{},env,fetcher,now));assert.equal(calls,1);
});
test('report requires admin authentication',async()=>{await assert.rejects(report(undefined,{},()=>assert.fail('must not read store'),now));});
