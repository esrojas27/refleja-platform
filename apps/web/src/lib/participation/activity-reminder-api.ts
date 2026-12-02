import { activityRequest } from "@/lib/participation/activity-api";
import { programsPath } from "@/lib/programs/program-api";

export type ReminderPage<T> = { items: T[]; page: number; size: number; totalElements: number; totalPages: number };
export type ReminderRound = { id: string; number: number; createdAt: string; createdBy: string; total: number; sent: number };
export type ReminderOverview = { programName: string; canManage: boolean;
  candidates: Array<{ enrollmentId: string; name: string; phone: string | null; phoneIssue: string | null }>;
  rounds: ReminderPage<ReminderRound> };
export type ReminderEntry = { recipient: { enrollmentId: string; name: string; sent: boolean; version: number; updatedAt: string | null; updatedBy: string | null };
  name: string; phone: string | null; phoneIssue: string | null; eligible: boolean; message: string; whatsappUrl: string | null };
export type ReminderRoundDetail = { round: ReminderRound; canManage: boolean; items: ReminderEntry[] };
export type ReminderEvent = { enrollmentId: string; name: string; sent: boolean; version: number; actor: string; recordedAt: string };
export type ReminderEmailEvent = { name: string; email: string; status: string; actor: string; requestedAt: string };
const path = (org: string, program: string) => `${programsPath(org)}/${encodeURIComponent(program)}/activity-reminders`;
export const previewActivityReminders = (org: string, program: string, page = 0, signal?: AbortSignal) =>
  activityRequest<ReminderOverview>(`${path(org, program)}?page=${page}`, "GET", 200, undefined, signal);
export const createReminderRound = (org: string, program: string, commandId: string) =>
  activityRequest<ReminderRoundDetail>(`${path(org, program)}/rounds`, "POST", 200, { commandId });
export const getReminderRound = (org: string, program: string, round: string, signal?: AbortSignal) =>
  activityRequest<ReminderRoundDetail>(`${path(org, program)}/rounds/${encodeURIComponent(round)}`, "GET", 200, undefined, signal);
export const markReminderSent = (org: string, program: string, round: string, enrollment: string, sent: boolean, version: number, commandId: string) =>
  activityRequest<ReminderRoundDetail>(`${path(org, program)}/rounds/${encodeURIComponent(round)}/participants/${encodeURIComponent(enrollment)}`,
    "POST", 200, { commandId, sent, version });
export const reminderHistory = (org: string, program: string, round: string, page = 0, signal?: AbortSignal) =>
  activityRequest<ReminderPage<ReminderEvent>>(`${path(org, program)}/rounds/${encodeURIComponent(round)}/history?page=${page}`, "GET", 200, undefined, signal);
export const reminderEmailHistory = (org: string, program: string, page = 0, signal?: AbortSignal) =>
  activityRequest<ReminderPage<ReminderEmailEvent>>(`${path(org, program)}/email-history?page=${page}`, "GET", 200, undefined, signal);
export const legacyReminderStatus: Record<string, string> = {
  SENT: "Aceptado por el proveedor de correo", FAILED: "No se pudo enviar", UNKNOWN: "Resultado no confirmado",
  REQUESTED: "Solicitud registrada", SKIPPED: "Omitido",
};
