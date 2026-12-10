import { EnrollmentArea } from "@/components/participation/enrollment-area";
import { ParticipantProgressArea } from "@/components/participation/participant-progress-area";

export default async function Page({ params, searchParams }: {
  params: Promise<{ organizationId: string; programId: string }>;
  searchParams: Promise<{ participante?: string | string[] }>;
}) {
  const { organizationId, programId } = await params;
  const { participante } = await searchParams;
  if (typeof participante === "string" && participante) {
    return <ParticipantProgressArea key={participante} organizationId={organizationId} programId={programId} enrollmentId={participante} />;
  }
  return <EnrollmentArea organizationId={organizationId} programId={programId} />;
}
