import { activityRequest } from "@/lib/participation/activity-api";
import { programsPath } from "@/lib/programs/program-api";

export type ReminderStatus = "REQUESTED" | "SENT" | "FAILED" | "UNKNOWN" | "SKIPPED";
export type ReminderItem = { kind: "ACTIVITY" | "SESSION_CLOSURE"; id: string; title: string; sessionName: string; detail: string };
export type ReminderPreview = {
  enrollmentId: string; name: string; email: string; items: ReminderItem[]; fingerprint: string;
  lastAttempt: { status: ReminderStatus; requestedAt: string } | null;
};
export type ReminderOverview = { programName: string; items: ReminderPreview[] };
const path = (org: string, program: string) => `${programsPath(org)}/${encodeURIComponent(program)}/activity-reminders`;
export const previewActivityReminders = (org: string, program: string, signal?: AbortSignal) =>
  activityRequest<ReminderOverview>(path(org, program), "GET", 200, undefined, signal);
export const sendActivityReminder = (org: string, program: string, person: ReminderPreview, commandId: string) =>
  activityRequest<{ enrollmentId: string; status: ReminderStatus }>(`${path(org, program)}/${encodeURIComponent(person.enrollmentId)}`,
    "POST", 200, { commandId, fingerprint: person.fingerprint, confirmed: true });

export const reminderResultLabel: Record<ReminderStatus, string> = {
  SENT: "Aceptado por el proveedor de correo",
  FAILED: "No se pudo enviar",
  UNKNOWN: "No se pudo confirmar el envío. Revisa antes de solicitar otro.",
  REQUESTED: "Envío en proceso o pendiente de confirmar",
  SKIPPED: "Omitido: los pendientes o el acceso cambiaron. Actualiza la lista.",
};
