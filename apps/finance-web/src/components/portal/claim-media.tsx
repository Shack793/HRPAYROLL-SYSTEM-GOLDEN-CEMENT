"use client";
import * as React from "react";
import { FileText } from "lucide-react";
import { useApi, ApiError, url } from "@/lib/api";

export function FilePreviews({ files }: { files: File[] }) {
  const [previews,setPreviews]=React.useState<{name:string;url:string|null}[]>([]);
  React.useEffect(()=>{const next=files.map(f=>({name:f.name,url:['image/jpeg','image/png','image/webp'].includes(f.type)?URL.createObjectURL(f):null}));setPreviews(next);return()=>next.forEach(p=>{if(p.url)URL.revokeObjectURL(p.url);});},[files]);
  return <div className="portal-claim-preview">{previews.map((p,i)=><figure key={i}>{p.url ? <img src={p.url} alt={`Attachment preview: ${p.name}`} /> : <div className="grid h-[76px] place-items-center"><FileText className="size-6 text-muted" /></div>}<figcaption title={p.name}>{p.name}</figcaption></figure>)}</div>;
}
export function ClaimMedia({ claimId, count }: { claimId:string;count:number }) {
  const q=useApi<{id:string;filename:string;content_type:string}[]>(count?`/api/v1/portal/claims/${claimId}/photos`:null);
  return <div className="portal-claim-preview">{q.data?.map(f=><a key={f.id} className="overflow-hidden rounded-xl border border-border" href={url(`/api/v1/portal/claims/${claimId}/photos/${f.id}`)} target="_blank" rel="noopener" aria-label={`Open attachment ${f.filename}`}>
    {['image/jpeg','image/png','image/webp'].includes(f.content_type)?<img className="h-20 w-24 object-cover" src={url(`/api/v1/portal/claims/${claimId}/photos/${f.id}`)} alt={f.filename} />:<span className="grid h-20 w-24 place-items-center text-xs text-muted"><FileText />{f.filename}</span>}</a>)}</div>;
}
export function uploadEvidence(path:string,form:FormData,onProgress:(percent:number)=>void):Promise<unknown> {
  return new Promise((resolve,reject)=>{const xhr=new XMLHttpRequest();xhr.open('POST',url(path));xhr.setRequestHeader('x-pms-csrf','1');xhr.setRequestHeader('accept','application/json');xhr.upload.onprogress=e=>{if(e.lengthComputable)onProgress(Math.round(e.loaded/e.total*100));};xhr.onerror=()=>reject(new ApiError(0,{title:'Upload interrupted',detail:'Check your connection and retry the upload.'}));xhr.onload=()=>{let body;try{body=JSON.parse(xhr.responseText||'{}');}catch{body={title:'Upload failed'};}if(xhr.status>=200&&xhr.status<300)resolve(body);else reject(new ApiError(xhr.status,body));};xhr.send(form);});
}
