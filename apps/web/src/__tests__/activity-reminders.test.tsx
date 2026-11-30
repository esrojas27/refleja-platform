import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { ActivityReminders } from "@/components/programs/activity-reminders";
import { previewActivityReminders, sendActivityReminder, type ReminderOverview } from "@/lib/participation/activity-reminder-api";
vi.mock("@/lib/participation/activity-reminder-api", async original => ({
  ...await original<typeof import("@/lib/participation/activity-reminder-api")>(), previewActivityReminders: vi.fn(), sendActivityReminder: vi.fn(),
}));
const overview: ReminderOverview = { programName: "Coach Ejecutivo", items: [
  { enrollmentId: "ana", name: "Ana Pérez", email: "ana@example.test", fingerprint: "a".repeat(64), lastAttempt: null,
    items: [{ kind: "ACTIVITY", id: "activity", title: "Mi reflexión", sessionName: "Interior", detail: "Formulario pendiente de envío." },
      { kind: "SESSION_CLOSURE", id: "session", title: "Encuesta de cierre", sessionName: "Fortalezas", detail: "Completa tu sesión." }] },
  { enrollmentId: "juan", name: "Juan Pérez", email: "juan@example.test", fingerprint: "b".repeat(64),
    lastAttempt: { status: "FAILED", requestedAt: "2026-11-29T15:00:00Z" },
    items: [{ kind: "ACTIVITY", id: "other", title: "Mi compromiso", sessionName: "Interior", detail: "Corrección pendiente." }] },
] };
beforeEach(() => {
  vi.mocked(previewActivityReminders).mockResolvedValue(overview);
  vi.mocked(sendActivityReminder).mockImplementation(async (_org, _program, person) => ({ enrollmentId: person.enrollmentId, status: "SENT" }));
});
afterEach(() => { cleanup(); vi.resetAllMocks(); });
async function open() {
  render(<ActivityReminders organizationId="org" programId="program" />);
  fireEvent.click(screen.getByRole("button", { name: "Recordar pendientes" }));
  await screen.findByLabelText(/Ana Pérez/);
}
it("requires selection and confirmation and previews each person's own items", async () => {
  await open();
  expect(screen.getByRole("button", { name: "Revisar envío (0)" }).hasAttribute("disabled")).toBe(true);
  fireEvent.click(screen.getByLabelText(/Ana Pérez/));
  fireEvent.click(screen.getByRole("button", { name: "Revisar envío (1)" }));
  expect(screen.getByText("Hola, Ana Pérez:")).toBeTruthy();
  expect(screen.getByText("Mi reflexión · Interior")).toBeTruthy();
  expect(screen.getByText("Encuesta de cierre · Fortalezas")).toBeTruthy();
  expect(screen.queryByText("Mi compromiso · Interior")).toBeNull();
  expect(screen.getByRole("link", { name: "Abrir encuesta de cierre" }).getAttribute("href")).toContain("#session-closure-session");
  expect(sendActivityReminder).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole("button", { name: "Confirmar y enviar correos" }));
  await screen.findByText("Aceptado por el proveedor de correo");
  expect(sendActivityReminder).toHaveBeenCalledTimes(1);
  expect(sendActivityReminder).toHaveBeenCalledWith("org", "program", overview.items[0], expect.any(String));
});
it("continues after a recipient fails and reports partial results without automatic retries", async () => {
  vi.mocked(sendActivityReminder).mockResolvedValueOnce({ enrollmentId: "ana", status: "FAILED" })
    .mockResolvedValueOnce({ enrollmentId: "juan", status: "SENT" });
  await open(); fireEvent.click(screen.getByLabelText(/Seleccionar todas/));
  fireEvent.click(screen.getByRole("button", { name: "Revisar envío (2)" }));
  fireEvent.click(screen.getByRole("button", { name: "Confirmar y enviar correos" }));
  await screen.findByText("Aceptado por el proveedor de correo");
  expect(screen.getByText("No se pudo enviar")).toBeTruthy();
  expect(sendActivityReminder).toHaveBeenCalledTimes(2);
  const calls = vi.mocked(sendActivityReminder).mock.calls;
  expect(calls[0][3]).toBe(calls[1][3]);
});
it("reports a changed preview as omitted and a lost response as unconfirmed", async () => {
  vi.mocked(sendActivityReminder).mockResolvedValueOnce({ enrollmentId: "ana", status: "SKIPPED" }).mockRejectedValueOnce(new Error("network"));
  await open(); fireEvent.click(screen.getByLabelText(/Seleccionar todas/));
  fireEvent.click(screen.getByRole("button", { name: "Revisar envío (2)" }));
  fireEvent.click(screen.getByRole("button", { name: "Confirmar y enviar correos" }));
  await screen.findByText(/No se pudo confirmar el envío/);
  expect(screen.getByText(/Omitido: los pendientes/)).toBeTruthy();expect(sendActivityReminder).toHaveBeenCalledTimes(2);
});
it("does not close or start another batch while a send is pending", async () => {
  let finish!: (value: { enrollmentId: string; status: "SENT" }) => void;
  vi.mocked(sendActivityReminder).mockImplementation(() => new Promise(resolve => { finish = resolve; }));
  await open(); fireEvent.click(screen.getByLabelText(/Ana Pérez/));fireEvent.click(screen.getByRole("button", { name: "Revisar envío (1)" }));
  fireEvent.click(screen.getByRole("button", { name: "Confirmar y enviar correos" }));
  await waitFor(() => expect(sendActivityReminder).toHaveBeenCalledOnce());
  expect(screen.getByRole("button", { name: /^Cerrar$/ }).hasAttribute("disabled")).toBe(true);
  fireEvent.click(screen.getByRole("button", { name: "Cerrar recordatorios" }));expect(screen.getByRole("dialog")).toBeTruthy();
  finish({ enrollmentId: "ana", status: "SENT" });await screen.findByText("Aceptado por el proveedor de correo");
});
it("handles no pending recipients without offering an empty send", async () => {
  vi.mocked(previewActivityReminders).mockResolvedValue({ programName: "Coach", items: [] });
  render(<ActivityReminders organizationId="org" programId="program" />);fireEvent.click(screen.getByRole("button", { name: "Recordar pendientes" }));
  await screen.findByText("No hay personas con pendientes disponibles para recordar.");
  expect(screen.getByRole("button", { name: "Revisar envío (0)" }).hasAttribute("disabled")).toBe(true);
});
