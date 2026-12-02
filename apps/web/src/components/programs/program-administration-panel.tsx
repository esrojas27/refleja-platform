"use client";

import { useEffect, useRef, useState, type FormEvent } from "react";
import { useRouter } from "next/navigation";
import { Pencil, Trash2 } from "lucide-react";
import { deleteProgram, editProgram, getProgram, getProgramDeletionPreview, programsPath, programErrorMessage,
  ProgramRequestError, type Program, type ProgramInput, type ProgramDeletionPreview } from "@/lib/programs/program-api";
import { ProgramModal } from "./program-modal";
import { useProgramState } from "./program-state-context";

export function ProgramAdministrationPanel({ program, onChanged }: { program: Program; onChanged: (value: Program) => void }) {
  const workspace = useProgramState();
  const [mode, setMode] = useState<"edit" | "delete">();
  const [message, setMessage] = useState("");
  function saved(value: Program) { onChanged(value); workspace?.update(value); }
  return <section className="mt-5" aria-label="Administración del programa">
    <div className="flex flex-wrap gap-3">
      <button type="button" className="rti-button-secondary" onClick={() => { setMessage(""); setMode("edit"); }}><Pencil aria-hidden="true" className="size-4" />Editar programa</button>
      <button type="button" className="rti-button-secondary text-red-700" onClick={() => { setMessage(""); setMode("delete"); }}><Trash2 aria-hidden="true" className="size-4" />Eliminar programa</button>
    </div>
    {message && <p className="mt-3 text-sm" role="status">{message}</p>}
    {mode === "edit" && <EditProgramDialog program={program} onChanged={saved} onClose={() => setMode(undefined)}
      onSaved={() => { setMode(undefined); setMessage("Cambios del programa guardados."); }} />}
    {mode === "delete" && <DeleteProgramDialog program={program} onClose={() => setMode(undefined)} />}
  </section>;
}

function EditProgramDialog({ program, onChanged, onClose, onSaved }: {
  program: Program; onChanged: (value: Program) => void; onClose: () => void; onSaved: () => void;
}) {
  const [current, setCurrent] = useState(program);
  const [input, setInput] = useState<ProgramInput>({ name: program.name, description: program.description ?? "",
    startDate: program.startDate ?? "", endDate: program.endDate ?? "" });
  const [pending, setPending] = useState(false);
  const [refreshNeeded, setRefreshNeeded] = useState(false);
  const [message, setMessage] = useState("");
  const busy = useRef(false);
  async function submit(event: FormEvent) {
    event.preventDefault();
    if (busy.current || refreshNeeded) return;
    if (!input.name.trim() || /[\u0000-\u001f\u007f]/.test(input.name) || input.startDate > input.endDate) {
      setMessage("Revisa el nombre y las fechas: el inicio no puede ser posterior al fin."); return;
    }
    busy.current = true; setPending(true); setMessage("");
    try { const result = await editProgram(program.organizationId, program.id, { ...input, version: current.version }); onChanged(result); onSaved(); }
    catch (error) {
      const uncertain = !(error instanceof ProgramRequestError) || error.status === 0 || error.status >= 500;
      setRefreshNeeded(uncertain || (error instanceof ProgramRequestError && error.status === 409));
      setMessage(uncertain ? "No se pudo confirmar el guardado. Actualiza los datos antes de volver a guardar." : programErrorMessage(error));
    } finally { busy.current = false; setPending(false); }
  }
  async function refresh() {
    if (busy.current) return;
    busy.current = true; setPending(true);
    try {
      const value = await getProgram(program.organizationId, program.id);
      setCurrent(value); onChanged(value); setInput({ name: value.name, description: value.description ?? "", startDate: value.startDate ?? "", endDate: value.endDate ?? "" });
      setRefreshNeeded(false); setMessage("Datos actualizados. Revisa los campos antes de guardar.");
    } catch (error) { setMessage(programErrorMessage(error)); }
    finally { busy.current = false; setPending(false); }
  }
  return <ProgramModal titleId="edit-program-title" closeLabel="Cerrar edición" onClose={() => { if (!busy.current) onClose(); }}>
    <h2 id="edit-program-title" className="text-2xl font-semibold">Editar programa</h2>
    <p className="mt-3 text-sm text-muted-foreground">Actualiza sus datos generales. Las fechas individuales de las sesiones se administran desde la agenda.</p>
    <form className="mt-5 space-y-4" onSubmit={event => void submit(event)}>
      <fieldset disabled={pending || refreshNeeded} className="space-y-4">
        <label className="block">Nombre<input className="rti-field mt-2" required maxLength={255} value={input.name} onChange={e => setInput({ ...input, name: e.target.value })} /></label>
        <label className="block">Descripción (opcional)<textarea className="rti-field mt-2 min-h-28" maxLength={10000} value={input.description} onChange={e => setInput({ ...input, description: e.target.value })} /></label>
        <div className="grid gap-4 sm:grid-cols-2">
          <label>Fecha de inicio<input className="rti-field mt-2" type="date" required min="0001-01-01" max="9999-12-31" value={input.startDate} onChange={e => setInput({ ...input, startDate: e.target.value })} /></label>
          <label>Fecha de fin<input className="rti-field mt-2" type="date" required min="0001-01-01" max="9999-12-31" value={input.endDate} onChange={e => setInput({ ...input, endDate: e.target.value })} /></label>
        </div>
      </fieldset>
      {message && <p role="status" className="rounded-xl bg-muted p-3 text-sm">{message}</p>}
      <div className="flex flex-wrap gap-3">
        <button type="submit" className="rti-button-primary" disabled={pending || refreshNeeded}>{pending ? "Guardando…" : "Guardar cambios"}</button>
        {refreshNeeded && <button type="button" className="rti-button-secondary" disabled={pending} onClick={() => void refresh()}>Actualizar datos</button>}
        <button type="button" className="rti-button-secondary" disabled={pending} onClick={onClose}>Cancelar</button>
      </div>
    </form>
  </ProgramModal>;
}

const countLabels: Record<string, string> = { dimensions: "Dimensiones", sessions: "Sesiones", activities: "Actividades",
  participants: "Participantes", forms: "Formularios", submissions: "Entregas de formularios", answers: "Respuestas",
  files: "Archivos y versiones PDF", images: "Imágenes de respuestas", discProfiles: "Fichas DISC", schedules: "Fechas de sesiones",
  invitations: "Invitaciones propias", notices: "Avisos", history: "Registros de historial",
  reminderRounds: "Rondas de recordatorios", reminderRecipients: "Registros de checklist" };

function DeleteProgramDialog({ program, onClose }: { program: Program; onClose: () => void }) {
  const router = useRouter();
  const [preview, setPreview] = useState<ProgramDeletionPreview>();
  const [name, setName] = useState("");
  const [pending, setPending] = useState(true);
  const [refreshNeeded, setRefreshNeeded] = useState(false);
  const [message, setMessage] = useState("");
  const busy = useRef(false);
  useEffect(() => {
    let active = true;
    busy.current = true;
    getProgramDeletionPreview(program.organizationId, program.id).then(value => {
      if (active) setPreview(value);
    }).catch(error => {
      if (active) { setMessage(programErrorMessage(error)); setRefreshNeeded(true); }
    }).finally(() => { if (active) { busy.current = false; setPending(false); } });
    return () => { active = false; };
  }, [program.organizationId, program.id]);
  async function load() {
    if (busy.current) return;
    busy.current = true; setPending(true); setPreview(undefined); setName(""); setMessage("");
    try { setPreview(await getProgramDeletionPreview(program.organizationId, program.id)); setRefreshNeeded(false); }
    catch (error) { setMessage(programErrorMessage(error)); setRefreshNeeded(true); }
    finally { busy.current = false; setPending(false); }
  }
  async function remove() {
    if (!preview || busy.current || refreshNeeded || name !== preview.program.name) return;
    busy.current = true; setPending(true); setMessage("");
    try {
      await deleteProgram(program.organizationId, program.id, { name, version: preview.program.version, previewToken: preview.previewToken, confirmed: true });
      router.replace(programsPath(program.organizationId)); router.refresh();
      onClose();
    } catch (error) {
      setRefreshNeeded(true); setName("");
      const uncertain = !(error instanceof ProgramRequestError) || error.status === 0 || error.status >= 500;
      setMessage(uncertain ? "No se pudo confirmar el resultado. Vuelve al listado para comprobar si el programa sigue disponible antes de repetir la eliminación." : programErrorMessage(error));
    } finally { busy.current = false; setPending(false); }
  }
  return <ProgramModal titleId="delete-program-title" closeLabel="Cerrar eliminación" onClose={() => { if (!busy.current) onClose(); }}>
    <h2 id="delete-program-title" className="text-2xl font-semibold">Eliminar programa definitivamente</h2>
    <p className="mt-3 break-words font-semibold">{preview?.program.name ?? program.name}</p>
    <p className="mt-4 rounded-xl border border-red-200 bg-red-50 p-4 text-sm text-red-900">Se eliminará toda la información de este programa: contenido, participantes, respuestas, progreso, agendas, archivos, DISC e historiales. Esta acción no se puede deshacer desde la aplicación.</p>
    {!preview && <button type="button" className="rti-button-secondary mt-4" disabled={pending} onClick={() => void load()}>{pending ? "Consultando…" : "Revisar información que se eliminará"}</button>}
    {preview && <>
      <dl className="mt-4 grid grid-cols-[1fr_auto] gap-x-4 gap-y-2 rounded-xl bg-muted/50 p-4 text-sm">
        {Object.entries(countLabels).map(([key, label]) => <div key={key} className="contents"><dt>{label}</dt><dd className="font-semibold">{preview.counts[key] ?? 0}</dd></div>)}
      </dl>
      <p className="mt-4 text-sm text-muted-foreground">Se conservan las cuentas de usuario, la organización, los demás programas y las plantillas compartidas. Solo se conservará un registro mínimo de esta eliminación. Los respaldos existentes siguen su plazo habitual de conservación.</p>
      <label className="mt-5 block text-sm">Para confirmar, escribe el nombre exacto: <strong className="break-words">{preview.program.name}</strong>
        <input className="rti-field mt-2" autoComplete="off" maxLength={255} disabled={pending || refreshNeeded} value={name} onChange={e => setName(e.target.value)} />
      </label>
      <button type="button" className="rti-button-primary mt-4 bg-red-700 text-white hover:bg-red-800" disabled={pending || refreshNeeded || name !== preview.program.name} onClick={() => void remove()}>{pending ? "Eliminando…" : "Eliminar definitivamente"}</button>
      {refreshNeeded && <button type="button" className="rti-button-secondary mt-3" disabled={pending} onClick={() => void load()}>Actualizar confirmación</button>}
    </>}
    {message && <p role="status" className="mt-4 rounded-xl bg-muted p-3 text-sm">{message}</p>}
    <button type="button" className="rti-button-secondary mt-4 ml-2" disabled={pending} onClick={onClose}>Cancelar</button>
  </ProgramModal>;
}
