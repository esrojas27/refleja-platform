"use client";

import Image from "next/image";
import { useEffect, useState } from "react";

export function OrganizationLogoPicker({ file, onChange, disabled = false }: {
  file?: File; onChange: (file?: File) => void; disabled?: boolean;
}) {
  const [preview, setPreview] = useState<{file: File; url: string}>();
  const [message, setMessage] = useState("");
  useEffect(() => {
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => { if (typeof reader.result === "string") setPreview({file, url: reader.result}); };
    reader.readAsDataURL(file);
    return () => { reader.onload = null; if (reader.readyState === FileReader.LOADING) reader.abort(); };
  }, [file]);
  return <div className="space-y-3">
    <label className="block text-sm font-medium">Logo de la organización (opcional)
      <input type="file" accept="image/png,image/jpeg" disabled={disabled} className="rti-field mt-2" onChange={event => {
        const chosen = event.target.files?.[0];
        if (chosen && (!['image/png', 'image/jpeg'].includes(chosen.type) || chosen.size > 2 * 1024 * 1024 || chosen.size === 0)) {
          setMessage("Selecciona una imagen PNG o JPG de hasta 2 MB."); event.target.value = ""; onChange(undefined); return;
        }
        setMessage(""); onChange(chosen);
      }} />
    </label>
    <p className="text-sm text-muted-foreground">PNG o JPG, hasta 2 MB y 2048 píxeles por lado. Aparecerá junto a Refleja Tu Interior en los correos de bienvenida.</p>
    {message && <p role="alert" className="text-sm text-destructive">{message}</p>}
    {file && preview?.file === file && <div className="rounded-2xl border border-border bg-white p-4"><Image src={preview.url} alt="Vista previa del logo de la organización" width={280} height={100} unoptimized className="h-24 w-full object-contain" /></div>}
  </div>;
}
