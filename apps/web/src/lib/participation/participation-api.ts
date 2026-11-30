import { fetchAuthSession } from "aws-amplify/auth";

export type PageResult<T> = { items: T[]; page: number; size: number; totalElements: number; totalPages: number };
export type InviteeRole = "COLLABORATOR" | "LEADER" | "COMPANY_ADMIN";
export type EnrollmentInput = { email: string; firstName: string; lastName: string; role: InviteeRole };
export type InvitationStatus = "DRAFT" | "PENDING" | "ACCEPTED" | "EXPIRED" | "REVOKED";
export const invitationStatusLabels: Record<InvitationStatus, string> = {
  DRAFT: "Sin enviar", PENDING: "Pendiente", ACCEPTED: "Aceptada", EXPIRED: "Vencida", REVOKED: "Revocada",
};
export type EnrollmentStatus = "PENDING_APPROVAL" | "INVITED" | "ACTIVE" | "SUSPENDED" | "COMPLETED" | "WITHDRAWN";
export type Enrollment = {
  id: string; organizationId: string; programId: string; status: EnrollmentStatus;
  version?: number; suspendedFromStatus?: "ACTIVE" | "COMPLETED" | null;
  access?: { roles: string[]; version: number; membershipStatus: string; userStatus: string };
  participant: { userId: string; membershipId: string; email: string; firstName: string | null; lastName: string | null };
  invitation: { id: string; role: InviteeRole; status: InvitationStatus; expiresAt: string | null; deliveryStatus: "PENDING" | "SENDING" | "SENT" | "FAILED" } | null;
};
export type FailedInvitation = { enrollmentId: string; email: string };
export type InvitationBatch = { sent: number; failed: number; inProgress: number; skipped: number; failures: FailedInvitation[] };
export type Invitation = {
  id: string; organizationId: string; organizationName: string; programId: string; programName: string;
  role: InviteeRole; status: Exclude<InvitationStatus, "DRAFT">; expiresAt: string | null;
};
export type AcceptedInvitation = { invitationId: string; role: InviteeRole; status: "ACCEPTED"; enrollmentId: string; enrollmentStatus: "ACTIVE" };
export type MyProgram = {
  id: string; organizationId: string; organizationName: string; name: string; description: string | null;
  status: "DRAFT" | "SCHEDULED" | "ACTIVE" | "COMPLETED" | "CANCELLED";
  startDate: string | null; endDate: string | null; version: number;
  enrollmentStatus?: "ACTIVE" | "COMPLETED";
};

export class ParticipationRequestError extends Error {
  constructor(public readonly status: number, public readonly fields: string[] = [], public readonly requestId?: string) {
    super("Participation request failed"); this.name = "ParticipationRequestError";
  }
}

export function enrollmentsPath(organizationId: string, programId: string) {
  return `/organizations/${encodeURIComponent(organizationId)}/programs/${encodeURIComponent(programId)}/enrollments`;
}

export function myProgramsPath(programId?: string) {
  return programId ? `/my-programs/${encodeURIComponent(programId)}` : "/my-programs";
}

async function request<T>(path: string, method: "GET" | "POST", expectedStatus: number, signal?: AbortSignal, input?: EnrollmentInput | {confirmed:true}): Promise<T> {
  signal?.throwIfAborted();
  const session = await fetchAuthSession();
  signal?.throwIfAborted();
  if (!session.tokens?.accessToken) throw new ParticipationRequestError(401);
  const base = process.env.NEXT_PUBLIC_API_BASE_URL;
  if (!base) throw new ParticipationRequestError(0);
  const response = await fetch(`${base.replace(/\/$/, "")}/api/v1${path}`, {
    method, signal, cache: "no-store",
    headers: { Authorization: `Bearer ${session.tokens.accessToken.toString()}`, ...(input ? { "Content-Type": "application/json" } : {}) },
    // No client-chosen user, status, invitation or tenant fields. Role is restricted to the inviteable organization-role contract.
    body: input ? JSON.stringify("confirmed" in input ? {confirmed:input.confirmed} : { email: input.email, firstName: input.firstName, lastName: input.lastName, role: input.role }) : undefined,
  });
  if (response.status !== expectedStatus) {
    const body = await response.json().catch(() => null);
    const fields = body?.code === "VALIDATION_ERROR" && Array.isArray(body.errors)
      ? body.errors.map((error: { field?: unknown }) => error?.field).filter((field: unknown): field is string =>
        typeof field === "string" && ["email", "firstName", "lastName", "role"].includes(field)) : [];
    const id = typeof body?.requestId === "string" && /^[a-f0-9-]{36}$/i.test(body.requestId) ? body.requestId : undefined;
    throw new ParticipationRequestError(response.status, fields, id);
  }
  return response.json() as Promise<T>;
}

export const listEnrollments = (org: string, program: string, page = 0, signal?: AbortSignal, size = 20) =>
  request<PageResult<Enrollment>>(`${enrollmentsPath(org, program)}?page=${page}&size=${size}`, "GET", 200, signal);
export const createEnrollment = (org: string, program: string, input: EnrollmentInput, signal?: AbortSignal) =>
  request<Enrollment>(enrollmentsPath(org, program), "POST", 201, signal, input);
export const retryInvitationDelivery = (org: string, program: string, enrollment: string, signal?: AbortSignal) =>
  request<Enrollment>(`${enrollmentsPath(org, program)}/${encodeURIComponent(enrollment)}/invitation-delivery`, "POST", 200, signal);
export const getWelcomeAvailability=(org:string,program:string,enrollment:string,signal?:AbortSignal)=>
  request<{available:boolean}>(`${enrollmentsPath(org,program)}/${encodeURIComponent(enrollment)}/welcome`,"GET",200,signal);
export const resendParticipantWelcome=(org:string,program:string,enrollment:string,signal?:AbortSignal)=>
  request<Enrollment>(`${enrollmentsPath(org,program)}/${encodeURIComponent(enrollment)}/welcome`,"POST",200,signal,{confirmed:true});
export async function sendProgramInvitations(org: string, program: string, signal?: AbortSignal): Promise<InvitationBatch> {
  const result = await request<InvitationBatch>(`${enrollmentsPath(org, program)}/invitation-delivery`, "POST", 200, signal);
  if (!result || ![result.sent, result.failed, result.inProgress, result.skipped].every(value => Number.isSafeInteger(value) && value >= 0)) {
    throw new ParticipationRequestError(0);
  }
  // Servers started before failure details were introduced return only the counts.
  // Normalize at the boundary so React never stores an undefined failure list.
  if (result.failures != null && !Array.isArray(result.failures)) throw new ParticipationRequestError(0);
  return { ...result, failures: result.failures ?? [] };
}
// Invited users can receive 403 from /me. Invitations require Cognito identity, not an already-active membership.
export const listInvitations = (page = 0, signal?: AbortSignal) =>
  request<PageResult<Invitation>>(`/invitations?page=${page}&size=20`, "GET", 200, signal);
export const acceptInvitation = (id: string, signal?: AbortSignal) =>
  request<AcceptedInvitation>(`/invitations/${encodeURIComponent(id)}/accept`, "POST", 200, signal);
export const listMyPrograms = (page = 0, signal?: AbortSignal) =>
  request<PageResult<MyProgram>>(`/me/programs?page=${page}&size=20`, "GET", 200, signal);
export const getMyProgram = (programId: string, signal?: AbortSignal) =>
  request<MyProgram>(`/me/programs/${encodeURIComponent(programId)}`, "GET", 200, signal);

export function participationErrorMessage(error: unknown) {
  const status = error instanceof ParticipationRequestError ? error.status : 0;
  const message = status === 401 ? "Tu sesión no está disponible. Inicia sesión de nuevo."
    : status === 403 ? "No tienes permiso para realizar esta operación."
    : status === 404 ? "La invitación o el recurso no está disponible para esta cuenta."
    : status === 400 ? "Revisa el correo, el nombre, el apellido y el tipo de invitación."
    : status === 409 ? "Ya existe un registro o su estado cambió. Actualiza el listado antes de reintentar."
    : status === 410 ? "La invitación venció. Solicita al consultor que revise tu acceso."
    : status === 503 ? "El servicio de invitaciones no está disponible. Revisa el listado antes de reintentar."
    : "No se pudo completar la consulta. Inténtalo de nuevo.";
  return message + (error instanceof ParticipationRequestError && error.requestId ? ` Referencia: ${error.requestId}` : "");
}

export function inviteeRoleLabel(role: InviteeRole) {
  return role === "COMPANY_ADMIN" ? "RRHH" : role === "LEADER" ? "Líder" : "Colaborador";
}

export function myProgramErrorMessage(error: unknown) {
  const status = error instanceof ParticipationRequestError ? error.status : 0;
  return status === 401 ? "Tu sesión no está disponible. Inicia sesión de nuevo."
    : status === 403 ? "No tienes acceso activo como colaborador."
    : status === 404 ? "El programa no está disponible para esta cuenta."
    : status === 400 ? "La página o el programa solicitado no es válido."
    : "No se pudieron consultar tus programas. Inténtalo de nuevo.";
}

export function deliveryMessage(status: NonNullable<Enrollment["invitation"]>["deliveryStatus"]) {
  return status === "SENT" ? "Envío solicitado al proveedor; no confirma recepción del correo."
    : status === "SENDING" ? "Envío en curso. Actualiza el listado para consultar el resultado."
    : status === "FAILED" ? "No se pudo solicitar el envío. Puedes reintentarlo."
    : "Envío pendiente. Puedes solicitarlo.";
}
