import { fetchAuthSession } from "aws-amplify/auth";

export async function organizationLogo(organizationId: string, file?: File, signal?: AbortSignal): Promise<{logoUrl: string | null}> {
  const base = process.env.NEXT_PUBLIC_API_BASE_URL;
  if (!base) throw new Error("El servicio no está disponible.");
  const session = await fetchAuthSession();
  if (!session.tokens?.accessToken) throw new Error("Tu sesión venció. Inicia sesión nuevamente.");
  const form = file ? new FormData() : undefined;
  if (form) form.set("logo", file!);
  const response = await fetch(`${base.replace(/\/$/, "")}/api/v1/organizations/${encodeURIComponent(organizationId)}/logo`, {
    method: file ? "PUT" : "GET", signal, cache: "no-store",
    headers: {Authorization: `Bearer ${session.tokens.accessToken.toString()}`}, body: form,
  });
  if (!response.ok) throw new Error(response.status === 400
    ? "Usa una imagen PNG o JPG de hasta 2 MB y 2048 píxeles por lado."
    : response.status === 403 || response.status === 404 ? "No tienes permiso para modificar el logo de esta organización."
    : response.status === 503 ? "No se pudo guardar el logo. Inténtalo nuevamente."
    : "No se pudo confirmar el resultado. Abre de nuevo esta sección antes de reintentar.");
  return response.json();
}
