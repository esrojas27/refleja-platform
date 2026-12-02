import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { ActivityReminders } from "@/components/programs/activity-reminders";
import { ActivityRequestError } from "@/lib/participation/activity-api";
import { previewActivityReminders, createReminderRound, getReminderRound, markReminderSent, reminderHistory, reminderEmailHistory,
  type ReminderOverview, type ReminderRoundDetail } from "@/lib/participation/activity-reminder-api";
vi.mock("@/lib/participation/activity-reminder-api", async original => ({
  ...await original<typeof import("@/lib/participation/activity-reminder-api")>(), previewActivityReminders: vi.fn(),
  createReminderRound: vi.fn(), getReminderRound: vi.fn(), markReminderSent: vi.fn(), reminderHistory: vi.fn(), reminderEmailHistory: vi.fn(),
}));
const round = { id: "round-1", number: 1, createdAt: "2026-12-01T18:00:00Z", createdBy: "Paula", total: 2, sent: 0 };
let current: ReminderRoundDetail;
const overview: ReminderOverview = { programName: "Coach Ejecutivo", canManage: true,
  candidates: [{ enrollmentId: "ana", name: "Ana Pérez", phone: "573001234567", phoneIssue: null },
    { enrollmentId: "juan", name: "Juan Pérez", phone: null, phoneIssue: "No tiene teléfono registrado." }],
  rounds: { items: [round], page: 0, size: 20, totalElements: 1, totalPages: 1 } };
beforeEach(() => {
  current = { round, canManage: true, items: [
    { recipient: { enrollmentId: "ana", name: "Ana Pérez", sent: false, version: 0, updatedAt: null, updatedBy: null }, name: "Ana Pérez",
      phone: "573001234567", phoneIssue: null, eligible: true, message: "🔔 Coach Ejecutivo | ¡Continúa tu proceso y sigue avanzando en tu desarrollo, Ana Pérez!\n\nContinúa aquí: https://reflejati.com/my-programs/program/activities",
      whatsappUrl: "https://api.whatsapp.com/send?phone=573001234567&text=%F0%9F%94%94%20recordatorio" },
    { recipient: { enrollmentId: "juan", name: "Juan Pérez", sent: false, version: 0, updatedAt: null, updatedBy: null }, name: "Juan Pérez",
      phone: null, phoneIssue: "No tiene teléfono registrado.", eligible: true, message: "Mensaje de Juan", whatsappUrl: null },
  ] };
  vi.mocked(previewActivityReminders).mockResolvedValue(overview);
  vi.mocked(getReminderRound).mockImplementation(async () => current);
  vi.mocked(createReminderRound).mockImplementation(async () => { current = { ...current, round: { ...round, id: "round-2", number: 2 } }; return current; });
  vi.mocked(markReminderSent).mockImplementation(async (_org, _program, _round, enrollment, sent) => {
    current = { ...current, round: { ...current.round, sent: sent ? 1 : 0 }, items: current.items.map(item => item.recipient.enrollmentId !== enrollment ? item :
      { ...item, recipient: { ...item.recipient, sent, version: item.recipient.version + 1, updatedAt: "2026-12-01T19:00:00Z", updatedBy: "Paula" } }) };
    return current;
  });
  vi.mocked(reminderHistory).mockResolvedValue({ items: [{ enrollmentId: "ana", name: "Ana Pérez", sent: true, version: 1, actor: "Paula", recordedAt: "2026-12-01T19:00:00Z" }], page: 0, size: 20, totalElements: 1, totalPages: 1 });
  vi.mocked(reminderEmailHistory).mockResolvedValue({ items: [{ name: "Ana Pérez", email: "ana@example.test", status: "SENT", actor: "Paula", requestedAt: "2026-11-30T19:00:00Z" }], page: 0, size: 20, totalElements: 1, totalPages: 1 });
});
afterEach(() => { cleanup(); vi.resetAllMocks(); });
async function open() {
  render(<ActivityReminders organizationId="org" programId="program" />);
  fireEvent.click(screen.getByRole("button", { name: "Recordar pendientes" }));
  await screen.findByRole("checkbox", { name: "Enviado a Ana Pérez" });
}
it("opens WhatsApp in another tab without marking an automatic send or showing individual tasks", async () => {
  await open();
  const link = screen.getByRole("link", { name: "Abrir WhatsApp para Ana Pérez" });
  expect(link.getAttribute("href")).toBe("https://api.whatsapp.com/send?phone=573001234567&text=%F0%9F%94%94%20recordatorio");
  expect(link.getAttribute("target")).toBe("_blank");
  expect(link.getAttribute("rel")).toContain("noopener");
  fireEvent.click(link);
  expect(markReminderSent).not.toHaveBeenCalled();
  expect(screen.getByRole<HTMLInputElement>("checkbox", { name: "Enviado a Ana Pérez" }).checked).toBe(false);
  expect(screen.getByText(/🔔 Coach Ejecutivo/)).toBeTruthy();
  expect(screen.queryByText(/Confirmar y enviar correos/)).toBeNull();
  expect(screen.queryByText(/Fecha límite/)).toBeNull();
});
it("keeps invalid contacts visible without enabling a chat", async () => {
  await open();
  expect(screen.getByText("No tiene teléfono registrado.")).toBeTruthy();
  expect(screen.queryByRole("link", { name: "Abrir WhatsApp para Juan Pérez" })).toBeNull();
  expect(screen.getByRole<HTMLButtonElement>("button", { name: "Abrir WhatsApp" }).disabled).toBe(true);
});
it("records manual marking and undo with the current version", async () => {
  await open();
  fireEvent.click(screen.getByRole("checkbox", { name: "Enviado a Ana Pérez" }));
  await waitFor(() => expect(markReminderSent).toHaveBeenCalledWith("org", "program", "round-1", "ana", true, 0, expect.any(String)));
  await screen.findByText(/Marcado como enviado por Paula/);
  await waitFor(() => expect(screen.getByRole<HTMLInputElement>("checkbox", { name: "Enviado a Ana Pérez" }).disabled).toBe(false));
  fireEvent.click(screen.getByRole("checkbox", { name: "Enviado a Ana Pérez" }));
  await waitFor(() => expect(markReminderSent).toHaveBeenLastCalledWith("org", "program", "round-1", "ana", false, 1, expect.any(String)));
  await screen.findByText(/Desmarcado por Paula/);
});
it("creates another round only on explicit request", async () => {
  await open(); expect(createReminderRound).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole("button", { name: "Nueva ronda de recordatorios" }));
  await waitFor(() => expect(createReminderRound).toHaveBeenCalledExactlyOnceWith("org", "program", expect.any(String)));
  await screen.findByRole("region", { name: "Checklist de la ronda 2" });
  expect(markReminderSent).not.toHaveBeenCalled();
});
it("shows manual audit history and retains previous email history separately", async () => {
  await open();
  fireEvent.click(screen.getByRole("button", { name: "Historial de la ronda" }));
  await screen.findByText("Marcó como enviado");
  expect(reminderHistory).toHaveBeenCalledWith("org", "program", "round-1", 0, expect.any(AbortSignal));
  fireEvent.click(screen.getByRole("button", { name: "Correos anteriores" }));
  await screen.findByText("Aceptado por el proveedor de correo");
  expect(markReminderSent).not.toHaveBeenCalled();
});
it("blocks blind retries after a conflict until the consultant refreshes", async () => {
  vi.mocked(markReminderSent).mockRejectedValue(new ActivityRequestError(409, [], undefined, "REMINDER_CHECKLIST_CHANGED"));
  await open(); fireEvent.click(screen.getByRole("checkbox", { name: "Enviado a Ana Pérez" }));
  await screen.findByText(/Otro consultor actualizó esta casilla/);
  expect(screen.getByRole<HTMLInputElement>("checkbox", { name: "Enviado a Ana Pérez" }).disabled).toBe(true);
  expect(markReminderSent).toHaveBeenCalledTimes(1);
  fireEvent.click(screen.getByRole("button", { name: "Actualizar recordatorios" }));
  await waitFor(() => expect(screen.getByRole<HTMLInputElement>("checkbox", { name: "Enviado a Ana Pérez" }).disabled).toBe(false));
  expect(markReminderSent).toHaveBeenCalledTimes(1);
});
it("does not create an empty round when nobody has eligible pending work", async () => {
  vi.mocked(previewActivityReminders).mockResolvedValue({ ...overview, candidates: [], rounds: { ...overview.rounds, items: [], totalElements: 0, totalPages: 0 } });
  render(<ActivityReminders organizationId="org" programId="program" />);fireEvent.click(screen.getByRole("button", { name: "Recordar pendientes" }));
  await screen.findByText(/No hay personas con pendientes disponibles/);
  expect(screen.getByRole<HTMLButtonElement>("button", { name: "Nueva ronda de recordatorios" }).disabled).toBe(true);
  expect(createReminderRound).not.toHaveBeenCalled();
});
