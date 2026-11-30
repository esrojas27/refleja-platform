"use client";
import {useEffect,useRef,useState} from "react";
import {getWelcomeAvailability,resendParticipantWelcome,participationErrorMessage,type Enrollment} from "@/lib/participation/participation-api";

export function ParticipantWelcomeAction({enrollment,onSaved}:{enrollment:Enrollment;onSaved:(value:Enrollment)=>void}) {
  const [available,setAvailable]=useState(false),[confirming,setConfirming]=useState(false),[pending,setPending]=useState(false),[message,setMessage]=useState("");
  const [attempt,setAttempt]=useState(0),[blocked,setBlocked]=useState(false);
  const sending=useRef(false),request=useRef<AbortController|null>(null);
  const {organizationId:org,programId:program,id}=enrollment;
  useEffect(()=>{
    const controller=new AbortController();
    const check=()=>{void getWelcomeAvailability(org,program,id,controller.signal).then(result=>{
      if(!controller.signal.aborted){setAvailable(result.available);setMessage(current=>current==="No se pudo comprobar si esta persona necesita el correo de bienvenida."?"":current);if(!result.available)setConfirming(false);}
    }).catch(()=>{if(!controller.signal.aborted){setAvailable(false);setMessage("No se pudo comprobar si esta persona necesita el correo de bienvenida.");}});};
    check();window.addEventListener("focus",check);
    return()=>{controller.abort();window.removeEventListener("focus",check);};
  },[org,program,id,attempt]);
  useEffect(()=>()=>request.current?.abort(),[]);
  async function send(){
    if(sending.current||blocked||!available)return;
    sending.current=true;setPending(true);setMessage("");
    const controller=new AbortController();request.current=controller;
    try{
      const result=await resendParticipantWelcome(org,program,id,controller.signal);
      if(controller.signal.aborted)return;
      if(result.invitation?.deliveryStatus==="SENT")onSaved(result);
      else{setMessage("El proveedor no confirmó el envío. Actualiza el listado antes de volver a intentarlo.");setBlocked(true);}
    }catch(error){if(!controller.signal.aborted){setMessage(participationErrorMessage(error)+" Actualiza el listado antes de reintentar.");setBlocked(true);setAttempt(v=>v+1);}}
    finally{sending.current=false;if(!controller.signal.aborted){setPending(false);setConfirming(false);}}
  }
  const first=enrollment.invitation?.status==="DRAFT";
  return <div className="space-y-3">
    {message&&<p role="status" className="text-sm">{message}</p>}
    {available&&!confirming&&<button type="button" className="rti-button-secondary" disabled={blocked} onClick={()=>setConfirming(true)}>{first?"Enviar correo de bienvenida":"Reenviar correo de bienvenida"}</button>}
    {available&&confirming&&<div role="group" aria-label="Confirmar correo de bienvenida" className="rounded-xl border border-border bg-muted/40 p-4">
      <p className="text-sm">Se enviará una nueva contraseña temporal. La persona deberá usar la del correo más reciente. ¿Deseas continuar?</p>
      <div className="mt-3 flex flex-wrap gap-3"><button type="button" className="rti-button-primary" disabled={pending||blocked} onClick={()=>void send()}>{pending?"Enviando…":"Confirmar envío de bienvenida"}</button>
      <button type="button" className="rti-button-secondary" disabled={pending} onClick={()=>setConfirming(false)}>Cancelar</button></div>
    </div>}
  </div>;
}
