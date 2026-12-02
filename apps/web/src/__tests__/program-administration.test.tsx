import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { ProgramAdministrationPanel } from "@/components/programs/program-administration-panel";
import { deleteProgram, editProgram, getProgramDeletionPreview, ProgramRequestError, type Program } from "@/lib/programs/program-api";

const navigation = vi.hoisted(() => ({ replace: vi.fn(), refresh: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => navigation }));
vi.mock("@/lib/programs/program-api", async original => ({ ...await original<typeof import("@/lib/programs/program-api")>(),
  editProgram: vi.fn(), deleteProgram: vi.fn(), getProgramDeletionPreview: vi.fn() }));
const program: Program = { id: "program", organizationId: "org", name: "Coach Ejecutivo", description: "Descripción",
  startDate: "2026-12-01", endDate: "2027-01-30", version: 4, status: "COMPLETED" };
beforeEach(() => {
  vi.mocked(getProgramDeletionPreview).mockResolvedValue({ program, counts: { participants: 21, files: 3 }, previewToken: "a".repeat(64) });
  vi.mocked(editProgram).mockResolvedValue({ ...program, name: "Coach nuevo", version: 5 });
  vi.mocked(deleteProgram).mockResolvedValue({ id: "program", deleted: true });
});
afterEach(() => { cleanup(); vi.clearAllMocks(); });

it("edits closed program metadata with its version and updates the detail", async () => {
  const changed = vi.fn();
  render(<ProgramAdministrationPanel program={program} onChanged={changed} />);
  fireEvent.click(screen.getByRole("button", { name: "Editar programa" }));
  const name = screen.getByLabelText("Nombre"); name.focus();
  fireEvent.change(name, { target: { value: "Coach nuevo" } });
  expect(document.activeElement).toBe(name);
  fireEvent.click(screen.getByRole("button", { name: "Guardar cambios" }));
  await waitFor(() => expect(editProgram).toHaveBeenCalledWith("org", "program", expect.objectContaining({ name: "Coach nuevo", version: 4 })));
  await screen.findByText("Cambios del programa guardados.");
  expect(changed).toHaveBeenCalledWith(expect.objectContaining({ status: "COMPLETED", version: 5 }));
});

it("prevents destructive submission until the exact name is entered and supports cancelling", async () => {
  render(<ProgramAdministrationPanel program={program} onChanged={vi.fn()} />);
  fireEvent.click(screen.getByRole("button", { name: "Eliminar programa" }));
  await screen.findByText("21");
  const remove = screen.getByRole("button", { name: "Eliminar definitivamente" });
  expect((remove as HTMLButtonElement).disabled).toBe(true);
  fireEvent.change(screen.getByRole("textbox"), { target: { value: "coach ejecutivo" } });
  expect((remove as HTMLButtonElement).disabled).toBe(true);
  fireEvent.change(screen.getByRole("textbox"), { target: { value: program.name } });
  expect((remove as HTMLButtonElement).disabled).toBe(false);
  fireEvent.click(screen.getByRole("button", { name: "Cancelar" }));
  expect(deleteProgram).not.toHaveBeenCalled();
  expect(screen.queryByRole("dialog")).toBeNull();
});

it("uses the fresh preview version and token, deletes once and returns to the list", async () => {
  vi.mocked(getProgramDeletionPreview).mockResolvedValue({ program: { ...program, version: 8 }, counts: {}, previewToken: "b".repeat(64) });
  render(<ProgramAdministrationPanel program={program} onChanged={vi.fn()} />);
  fireEvent.click(screen.getByRole("button", { name: "Eliminar programa" }));
  await screen.findByRole("textbox");
  fireEvent.change(screen.getByRole("textbox"), { target: { value: program.name } });
  fireEvent.click(screen.getByRole("button", { name: "Eliminar definitivamente" }));
  await waitFor(() => expect(navigation.replace).toHaveBeenCalledWith("/organizations/org/programs"));
  expect(deleteProgram).toHaveBeenCalledExactlyOnceWith("org", "program", { name: program.name, version: 8, previewToken: "b".repeat(64), confirmed: true });
});

it("requires another preview and explicit confirmation after concurrent changes", async () => {
  vi.mocked(deleteProgram).mockRejectedValue(new ProgramRequestError(409, [], undefined, "PROGRAM_DELETE_PREVIEW_CHANGED"));
  render(<ProgramAdministrationPanel program={program} onChanged={vi.fn()} />);
  fireEvent.click(screen.getByRole("button", { name: "Eliminar programa" }));
  await screen.findByRole("textbox");
  fireEvent.change(screen.getByRole("textbox"), { target: { value: program.name } });
  fireEvent.click(screen.getByRole("button", { name: "Eliminar definitivamente" }));
  await screen.findByText(/Cambió la información del programa/);
  expect((screen.getByRole("button", { name: "Eliminar definitivamente" }) as HTMLButtonElement).disabled).toBe(true);
  fireEvent.click(screen.getByRole("button", { name: "Actualizar confirmación" }));
  await waitFor(() => expect(getProgramDeletionPreview).toHaveBeenCalledTimes(2));
  await waitFor(() => expect((screen.getByRole("textbox") as HTMLInputElement).disabled).toBe(false));
  expect((screen.getByRole("textbox") as HTMLInputElement).value).toBe("");
  expect(deleteProgram).toHaveBeenCalledTimes(1);
});

it("never retries automatically after an uncertain deletion result", async () => {
  vi.mocked(deleteProgram).mockRejectedValue(new TypeError("Network interrupted"));
  render(<ProgramAdministrationPanel program={program} onChanged={vi.fn()} />);
  fireEvent.click(screen.getByRole("button", { name: "Eliminar programa" }));
  await screen.findByRole("textbox");
  fireEvent.change(screen.getByRole("textbox"), { target: { value: program.name } });
  fireEvent.click(screen.getByRole("button", { name: "Eliminar definitivamente" }));
  await screen.findByText(/No se pudo confirmar el resultado/);
  expect(deleteProgram).toHaveBeenCalledTimes(1);
  expect((screen.getByRole("button", { name: "Eliminar definitivamente" }) as HTMLButtonElement).disabled).toBe(true);
});
