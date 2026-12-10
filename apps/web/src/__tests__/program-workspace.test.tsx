import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { act, cleanup, render, screen } from "@testing-library/react";
import { ProgramWorkspace } from "@/components/programs/program-workspace";
import { fetchCurrentIdentity } from "@/lib/auth/authenticated-api";
import { getProgram } from "@/lib/programs/program-api";
vi.mock("@/lib/programs/program-api", async original => ({
  ...await original<typeof import("@/lib/programs/program-api")>(), getProgram: vi.fn(),
}));

const { usePathname } = vi.hoisted(() => ({ usePathname: vi.fn() }));

vi.mock("next/navigation", () => ({ usePathname }));
vi.mock("@/lib/auth/authenticated-api", () => ({ fetchCurrentIdentity: vi.fn() }));

beforeEach(() => {
  vi.mocked(getProgram).mockResolvedValue({ id: "program-a", organizationId: "org-a", status: "ACTIVE" } as Awaited<ReturnType<typeof getProgram>>);
  vi.mocked(fetchCurrentIdentity).mockResolvedValue({
    cognitoSubject: "subject", user: { id: "user", email: "consultant@example.com", firstName: null, lastName: null },
    organizations: [], activeOrganizationId: "org-a", roles: ["CONSULTANT"],
  });
});

afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});

it.each(["CONSULTANT","LEADER"])("offers file consultation to %s and marks the section active",async role=>{
  vi.mocked(fetchCurrentIdentity).mockResolvedValue({cognitoSubject:"subject",user:{id:"u",email:"u@example.test",firstName:null,lastName:null},
    organizations:[],activeOrganizationId:"org-a",roles:[role]});
  usePathname.mockReturnValue("/organizations/org-a/programs/program-a/files");
  render(<ProgramWorkspace organizationId="org-a" programId="program-a"><p>Archivos del programa</p></ProgramWorkspace>);
  expect((await screen.findByRole("link",{name:"Archivos"})).getAttribute("aria-current")).toBe("page");
});
it.each([["COLLABORATOR","org-a"],["CONSULTANT","other-org"]])("hides management files for %s in %s",async(role,activeOrganizationId)=>{
  vi.mocked(fetchCurrentIdentity).mockResolvedValue({cognitoSubject:"subject",user:{id:"u",email:"u@example.test",firstName:null,lastName:null},
    organizations:[],activeOrganizationId,roles:[role]});
  usePathname.mockReturnValue("/organizations/org-a/programs/program-a");
  await act(async()=>{render(<ProgramWorkspace organizationId="org-a" programId="program-a"><p>Programa</p></ProgramWorkspace>);});
  expect(screen.queryByRole("link",{name:"Archivos"})).toBeNull();
});

it("offers only implemented program destinations and marks the overview as active", async () => {
  usePathname.mockReturnValue("/organizations/org-a/programs/program-a");

  render(
    <ProgramWorkspace organizationId="org-a" programId="program-a">
      <p>Contenido real</p>
    </ProgramWorkspace>,
  );

  expect(screen.getByRole("navigation", { name: "Secciones del programa" })).toBeTruthy();
  expect(screen.getByRole("link", { name: "Resumen" }).getAttribute("href")).toBe("/organizations/org-a/programs/program-a");
  expect(screen.getByRole("link", { name: "Resumen" }).getAttribute("aria-current")).toBe("page");
  expect(screen.getByRole("link", { name: "Colaboradores" }).getAttribute("href")).toBe("/organizations/org-a/programs/program-a/enrollments");
  expect(screen.getByRole("link", { name: "Contenido" }).getAttribute("href")).toBe("/organizations/org-a/programs/program-a/content");
  expect((await screen.findByRole("link", { name: "Actividades" })).getAttribute("href")).toBe("/organizations/org-a/programs/program-a/activities");
  expect(screen.getByRole("link", { name: "Progreso" }).getAttribute("href")).toBe("/organizations/org-a/programs/program-a/progress");
  expect(screen.getByText("Contenido real")).toBeTruthy();
  expect(screen.queryByRole("link", { name: /evaluaciones/i })).toBeNull();
});

it("shows HR only consultation destinations and blocks a direct link to files", async () => {
  vi.mocked(fetchCurrentIdentity).mockResolvedValue({
    cognitoSubject: "subject", user: { id: "user", email: "hr@example.test", firstName: null, lastName: null },
    organizations: [], activeOrganizationId: "org-a", roles: ["COMPANY_ADMIN"],
  });
  usePathname.mockReturnValue("/organizations/org-a/programs/program-a/files");
  render(<ProgramWorkspace organizationId="org-a" programId="program-a"><p>Archivos del programa</p></ProgramWorkspace>);
  await screen.findByText("Esta sección no está disponible para RRHH.");
  expect(screen.queryByText("Archivos del programa")).toBeNull();
  for (const name of ["Agenda", "Actividades", "Reportes", "Resultados de encuestas", "Archivos"]) {
    expect(screen.queryByRole("link", { name })).toBeNull();
  }
  for (const name of ["Resumen", "Contenido", "Colaboradores", "Progreso", "DISC"]) {
    expect(screen.getByRole("link", { name })).toBeTruthy();
  }
});

it("marks progress as active", () => {
  usePathname.mockReturnValue("/organizations/org-a/programs/program-a/progress");
  render(<ProgramWorkspace organizationId="org-a" programId="program-a"><p>Progreso real</p></ProgramWorkspace>);
  expect(screen.getByRole("link", { name: "Progreso" }).getAttribute("aria-current")).toBe("page");
});

it("shows the results destination only to a consultant in the active organization", async () => {
  usePathname.mockReturnValue("/organizations/org-a/programs/program-a/survey-results");
  render(<ProgramWorkspace organizationId="org-a" programId="program-a"><p>Resultados</p></ProgramWorkspace>);
  expect((await screen.findByRole("link", { name: "Resultados de encuestas" })).getAttribute("aria-current")).toBe("page");
  expect(screen.getByRole("link", { name: "Reportes" }).getAttribute("href")).toBe("/organizations/org-a/programs/program-a/reports");
  cleanup();
  vi.mocked(fetchCurrentIdentity).mockResolvedValue({ cognitoSubject: "subject",
    user: { id: "u", email: "leader@example.test", firstName: null, lastName: null }, organizations: [],
    activeOrganizationId: "org-a", roles: ["LEADER", "COMPANY_ADMIN"] });
  render(<ProgramWorkspace organizationId="org-a" programId="program-a"><p>Resultados</p></ProgramWorkspace>);
  await screen.findByRole("link", { name: "DISC" });
  expect(screen.queryByRole("link", { name: "Resultados de encuestas" })).toBeNull();
  expect(screen.queryByRole("link", { name: "Reportes" })).toBeNull();
});

it("marks program content as active", () => {
  usePathname.mockReturnValue("/organizations/org-a/programs/program-a/content");
  render(<ProgramWorkspace organizationId="org-a" programId="program-a"><p>Contenido real</p></ProgramWorkspace>);
  expect(screen.getByRole("link", { name: "Contenido" }).getAttribute("aria-current")).toBe("page");
});

it("shows DISC to authorized consultants, leaders and HR", async () => {
  usePathname.mockReturnValue("/organizations/org-a/programs/program-a/disc");
  render(<ProgramWorkspace organizationId="org-a" programId="program-a"><p>Ficha</p></ProgramWorkspace>);
  expect((await screen.findByRole("link", { name: "DISC" })).getAttribute("aria-current")).toBe("page");

  cleanup();
  vi.mocked(fetchCurrentIdentity).mockResolvedValue({
    cognitoSubject: "subject", user: { id: "user", email: "hr@example.com", firstName: null, lastName: null },
    organizations: [], activeOrganizationId: "org-a", roles: ["COMPANY_ADMIN"],
  });
  render(<ProgramWorkspace organizationId="org-a" programId="program-a"><p>Ficha</p></ProgramWorkspace>);
  expect(await screen.findByRole("link", { name: "DISC" })).toBeTruthy();
});

it("marks collaborators as active and preserves encoded route segments", () => {
  usePathname.mockReturnValue("/organizations/org%20a/programs/program%2Fa/enrollments");

  render(
    <ProgramWorkspace organizationId="org a" programId="program/a">
      <p>Colaboradores</p>
    </ProgramWorkspace>,
  );

  expect(screen.getByRole("link", { name: "Colaboradores" }).getAttribute("aria-current")).toBe("page");
  expect(screen.getByRole("link", { name: "Todos los programas" }).getAttribute("href")).toBe("/organizations/org%20a/programs");
});
