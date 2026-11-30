import {ingest,report} from '../telemetry.mjs';
import {HttpError} from '../core.mjs';
export const config={api:{bodyParser:false}};
export default async function handler(req,res) {
 res.setHeader('Cache-Control','no-store');
 try {
  if(req.method==='GET') return res.status(200).json(await report(req.headers.authorization));
  if(req.method!=='POST') throw new HttpError(405,'method_not_allowed');
  if(!/^application\/json(?:;|$)/i.test(req.headers['content-type']||'')) throw new HttpError(415,'json_required');
  const chunks=[];let size=0;
  for await(const c of req){size+=c.length;if(size>24576) throw new HttpError(413,'request_too_large');chunks.push(Buffer.from(c));}
  return res.status(200).json(await ingest(Buffer.concat(chunks),req.headers));
 }catch(e){return res.status(e instanceof HttpError?e.status:500).json({detail:e instanceof HttpError?e.message:'internal_error'});}
}
