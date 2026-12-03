"use client";

import Image from "next/image";
import { useEffect, useRef, useState } from "react";
import { OrganizationLogoPicker } from "@/components/organizations/organization-logo-picker";
import { organizationLogo } from "@/lib/organizations/organization-logo-api";

export function OrganizationLogoPanel({ organizationId }: {organizationId: string}) {
  const [open, setOpen] = useState(false);
  const [file, setFile] = useState<File>();
  const [url, setUrl] = useState<string | null>(null);
  const [pending, setPending] = useState(false);
  const [message, setMessage] = useState("");
  const active = useRef<AbortController | null>(null);
  const saving = useRef(false);
  useEffect(() => {
    if (!open) return;
    const controller = new AbortController(); active.current = controller;
    organizationLogo(organizationId, undefined, controller.signal).then(result => {
      if (!controller.signal.aborted) { setUrl(result.logoUrl); setMessage(result.logoUrl ? "" : "Sin logo. Los correos mostrarán únicamente Refleja Tu Interior."); }
    }).catch(error => { if (!controller.signal.aborted) setMessage(error.message); })
      .finally(() => { if (!controller.signal.aborted) setPending(false); });
    return () => { controller.abort(); active.current?.abort(); };
  }, [organizationId, open]);
  async function save() {
    if (!file || saving.current || pending) return;
    saving.current = true; setPending(true); setMessage("Guardando logo…");
    const controller = new AbortController(); active.current = controller;
    try {
      const result = await organizationLogo(organizationId, file, controller.signal);
      if (!controller.signal.aborted) { setUrl(result.logoUrl); setFile(undefined); setMessage("Logo guardado. Se usará en los próximos correos de esta organización."); }
    } catch (error) { if (!controller.signal.aborted) setMessage(error instanceof Error ? error.message : "No se pudo guardar el logo."); }
    finally { saving.current=false; if (!controller.signal.aborted) setPending(false); }
  }
  return <div className="mt-5">
    <button type="button" className="rti-button-secondary" aria-expanded={open} onClick={() => {
      if (!open) { setPending(true); setMessage("Cargando logo…"); }
      setOpen(value => !value);
    }}>Logo de la organización</button>
    {open && <section aria-label="Logo de la organización" className="mt-4 max-w-xl space-y-4 rounded-2xl border border-border p-5">
      <h2 className="text-xl">Logo en los correos de bienvenida</h2>
      {url && !file && <Image src={url} alt="Logo actual de la organización" width={280} height={100} unoptimized className="h-24 w-full rounded-xl bg-white object-contain p-2" />}
      <OrganizationLogoPicker file={file} onChange={setFile} disabled={pending} />
      {message && <p role="status" className="text-sm">{message}</p>}
      <button type="button" className="rti-button-primary" disabled={pending || !file} onClick={save}>{pending ? "Espera…" : "Guardar logo"}</button>
    </section>}
  </div>;
}
