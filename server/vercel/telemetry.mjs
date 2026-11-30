import {verifyProof,sha256} from './installation-auth.mjs';
import {HttpError,authenticate} from './core.mjs';
export function validateSessions(body,now=Date.now()) {
 if(!body || Object.keys(body).join(',')!=='sessions' || !Array.isArray(body.sessions) || body.sessions.length<1 || body.sessions.length>128) throw new HttpError(422,'invalid_sessions');
 const ids=new Set();
 for(const s of body.sessions) {
  if(!s || Object.keys(s).sort().join(',')!=='anr,build,id,started' || !/^[a-f0-9-]{36}$/.test(s.id)|| ids.has(s.id) || !Number.isSafeInteger(s.build)||s.build<1||s.build>1000000 || !Number.isSafeInteger(s.started)||s.started<now-30*86400000||s.started>now+60000 || typeof s.anr!=='boolean') throw new HttpError(422,'invalid_sessions');
  ids.add(s.id);
 }
 return body.sessions;
}
export async function redis(command,env=process.env,fetcher=fetch) {
 const url=env.NOTOUCH2_KV_REST_API_URL||env.UPSTASH_REDIS_REST_URL||env.KV_REST_API_URL;
 const token=env.NOTOUCH2_KV_REST_API_TOKEN||env.UPSTASH_REDIS_REST_TOKEN||env.KV_REST_API_TOKEN;
 if(!/^https:\/\/[^/]+\/?$/.test(url||'')||!token) throw new HttpError(503,'telemetry_store_unavailable');
 try {
  const r=await fetcher(url,{method:'POST',redirect:'error',signal:AbortSignal.timeout(5000),headers:{Authorization:`Bearer ${token}`,'Content-Type':'application/json'},body:JSON.stringify(command)});
  if(!r.ok) throw Error(); const b=await r.json(); if(b.error) throw Error(); return b.result;
 } catch {throw new HttpError(503,'telemetry_store_unavailable');}
}
// Entire batch is atomic; replays/retries cannot increase either counter twice.
export const ingestScript=`
local q=tonumber(redis.call('GET',KEYS[1]) or '0')
if q>=30 then return -1 end
redis.call('INCR',KEYS[1]); redis.call('EXPIRE',KEYS[1],120)
local rows=cjson.decode(ARGV[1])
for _,r in ipairs(rows) do
 local meta=redis.call('GET','nt:health:m:'..ARGV[2]..':'..r.id)
 if meta and meta~=tostring(r.started)..':'..r.build then return -2 end
end
for _,r in ipairs(rows) do
 local s='nt:health:s:'..ARGV[2]..':'..r.id
 redis.call('SET','nt:health:m:'..ARGV[2]..':'..r.id,tostring(r.started)..':'..r.build,'EX',3888000)
 local metric='nt:health:d:'..r.day..':'..r.build
 local old=redis.call('GET',s)
 if not old then redis.call('HINCRBY',metric,'sessions',1) end
 if r.anr and old~='1' then redis.call('HINCRBY',metric,'anrs',1) end
 local value=(r.anr or old=='1') and '1' or '0'
 redis.call('SET',s,value,'EX',3888000)
 redis.call('EXPIRE',metric,3888000)
 redis.call('SADD','nt:health:days:'..r.day,tostring(r.build))
 redis.call('EXPIRE','nt:health:days:'..r.day,3888000)
end
return 1`;
export async function ingest(raw,headers,env=process.env,fetcher=fetch,now=Date.now()) {
 if(!Buffer.isBuffer(raw)||raw.length>24576) throw new HttpError(413,'request_too_large');
 const identity=verifyProof(headers,raw,now,'/v1/telemetry/sessions');
 let body;try {body=JSON.parse(raw.toString());}catch{throw new HttpError(422,'invalid_sessions');}
 const sessions=validateSessions(body,now);
 const rows=sessions.map(s=>({...s,day:new Date(s.started+9*3600000).toISOString().slice(0,10)}));
 const result=await redis(['EVAL',ingestScript,1,`nt:health:q:${identity.id}:${Math.floor(now/60000)}`,JSON.stringify(rows),sha256(identity.id)],env,fetcher);
 if(result===-1) throw new HttpError(429,'telemetry_rate_limited');
 if(result===-2) throw new HttpError(409,'session_metadata_changed');
 if(result!==1) throw new HttpError(503,'telemetry_store_unavailable');
 return {accepted:sessions.length};
}
export function summarize(day,build,sessions,anrs) {
 const rate=sessions>0?anrs/sessions:null;
 return {day,build,sessions,anr_terminated_sessions:anrs,rate,percent:rate===null?null:rate*100,observed_target_met:rate===null?null:rate<0.01};
}
export async function report(authorization,env=process.env,fetcher=fetch,now=Date.now()) {
 authenticate(authorization,{...env,NOTOUCH_TOKEN_SHA256:env.NOTOUCH_TELEMETRY_TOKEN_SHA256||env.NOTOUCH_TOKEN_SHA256});
 const rows=[];
 for(let ago=0;ago<30;ago++) {
  const day=new Date(now+9*3600000-ago*86400000).toISOString().slice(0,10);
  const builds=await redis(['SMEMBERS',`nt:health:days:${day}`],env,fetcher);
  for(const build of builds||[]) {
   const [s,a]=await redis(['HMGET',`nt:health:d:${day}:${build}`,'sessions','anrs'],env,fetcher);
   rows.push(summarize(day,Number(build),Number(s||0),Number(a||0)));
  }
 }
 return {metric:'android_anr_terminated_process_sessions',timezone:'Asia/Seoul',target:0.01,provisional:true,limitations:'Android 11+ only; uploaded sessions only; ANR termination is observed on a subsequent launch. Recovered ANRs and never-reopened apps can be missed. Not Play or Crashlytics ANR rate.',rows};
}
