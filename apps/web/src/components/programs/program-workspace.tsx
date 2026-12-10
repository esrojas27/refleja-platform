"use client";

import Link from "next/link";
import { BarChart3, BookOpenText, BrainCircuit, CheckSquare2, ChevronLeft, ListTree, UsersRound, ChartNoAxesCombined, FileChartColumn, CalendarDays, FolderOpen } from "lucide-react";
import { usePathname } from "next/navigation";
import { useEffect, useState, type ReactNode } from "react";
import { fetchCurrentIdentity } from "@/lib/auth/authenticated-api";
import { programsPath } from "@/lib/programs/program-api";
import { ProgramStateProvider } from "./program-state-context";

type WorkspaceItem = {
  href: string;
  label: string;
  icon: typeof BookOpenText;
  active: (pathname: string) => boolean;
};

export function ProgramWorkspace({
  organizationId,
  programId,
  children,
}: {
  organizationId: string;
  programId: string;
  children: ReactNode;
}) {
  const pathname = usePathname();
  const [permissions, setPermissions] = useState({ organizationId: "", disc: false, results: false, files: false, hr: false });
  const programPath = `${programsPath(organizationId)}/${encodeURIComponent(programId)}`;

  useEffect(() => {
    const controller = new AbortController();
    fetchCurrentIdentity(organizationId, controller.signal)
      .then(identity => { if (!controller.signal.aborted) setPermissions({ organizationId,
        hr: identity.activeOrganizationId === organizationId && identity.roles.includes("COMPANY_ADMIN") && !identity.roles.includes("CONSULTANT"),
        files: identity.activeOrganizationId === organizationId && (identity.roles.includes("CONSULTANT") || identity.roles.includes("LEADER") && !identity.roles.includes("COMPANY_ADMIN")),
        disc: identity.activeOrganizationId === organizationId && identity.roles.some(role => ["CONSULTANT","LEADER","COMPANY_ADMIN"].includes(role)),
        results: identity.activeOrganizationId === organizationId && identity.roles.includes("CONSULTANT") }); })
      .catch(() => { if (!controller.signal.aborted) setPermissions({ organizationId, disc: false, results: false, files: false, hr: false }); });
    return () => controller.abort();
  }, [organizationId]);

  const items: WorkspaceItem[] = [
    { href: `${programPath}/agenda`, label: "Agenda", icon: CalendarDays, active: current => current === `${programPath}/agenda` },
    {
      href: programPath,
      label: "Resumen",
      icon: BookOpenText,
      active: current => current === programPath,
    },
    {
      href: `${programPath}/content`,
      label: "Contenido",
      icon: ListTree,
      active: current => current === `${programPath}/content`,
    },
    {
      href: `${programPath}/enrollments`,
      label: "Colaboradores",
      icon: UsersRound,
      active: current => current === `${programPath}/enrollments` || current.startsWith(`${programPath}/enrollments/`),
    },
    {
      href: `${programPath}/activities`,
      label: "Actividades",
      icon: CheckSquare2,
      active: current => current === `${programPath}/activities`,
    },
    {
      href: `${programPath}/progress`,
      label: "Progreso",
      icon: BarChart3,
      active: current => current === `${programPath}/progress`,
    },
    ...(permissions.organizationId === organizationId && permissions.results ? [{
      href: `${programPath}/reports`,
      label: "Reportes",
      icon: FileChartColumn,
      active: (current: string) => current === `${programPath}/reports`,
    }, {
      href: `${programPath}/survey-results`,
      label: "Resultados de encuestas",
      icon: ChartNoAxesCombined,
      active: (current: string) => current === `${programPath}/survey-results`,
    }] : []),
    ...(permissions.organizationId === organizationId && permissions.files ? [{
      href: `${programPath}/files`, label: "Archivos", icon: FolderOpen, active: (current: string) => current === `${programPath}/files`,
    }] : []),
    ...(permissions.organizationId === organizationId && permissions.disc ? [{
      href: `${programPath}/disc`,
      label: "DISC",
      icon: BrainCircuit,
      active: (current: string) => current === `${programPath}/disc`,
    }] : []),
  ];

  return (
    <div className="rti-workspace">
      <aside className="rti-workspace-sidebar" aria-label="Espacio de trabajo del programa">
        <div className="px-3 pb-3 pt-2">
          <p className="rti-kicker">Espacio de trabajo</p>
          <p className="mt-2 text-lg font-semibold">Programa</p>
        </div>
        <nav aria-label="Secciones del programa" className="rti-workspace-nav">
          {items.filter(item => !["Agenda", "Actividades"].includes(item.label) || permissions.organizationId === organizationId && !permissions.hr).map(item => {
            const Icon = item.icon;
            const selected = item.active(pathname);
            return (
              <Link
                key={item.href}
                href={item.href}
                aria-current={selected ? "page" : undefined}
                className={`inline-flex min-h-11 shrink-0 items-center gap-3 rounded-xl px-3 py-2 text-sm font-semibold transition-colors focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ring ${
                  selected
                    ? "bg-primary text-primary-foreground shadow-sm"
                    : "text-muted-foreground hover:bg-secondary hover:text-foreground"
                }`}
              >
                <Icon aria-hidden="true" className="size-4" />
                {item.label}
              </Link>
            );
          })}
        </nav>
        <div className="mt-3 border-t border-border/70 px-3 pt-4">
          <Link href={programsPath(organizationId)} className="inline-flex items-center gap-2 text-sm font-semibold text-primary hover:underline">
            <ChevronLeft aria-hidden="true" className="size-4" />
            Todos los programas
          </Link>
        </div>
      </aside>
      <div className="rti-workspace-content"><ProgramStateProvider organizationId={organizationId} programId={programId}
        pathname={pathname}>{permissions.organizationId === organizationId && permissions.hr
          && ["agenda", "activities", "reports", "survey-results", "files"].some(section => pathname === `${programPath}/${section}`)
            ? <p className="rti-surface p-6" role="status">Esta sección no está disponible para RRHH.</p>
            : children}</ProgramStateProvider></div>
    </div>
  );
}
