import {afterEach,beforeEach,expect,it,vi} from "vitest";
import {fetchAuthSession} from "aws-amplify/auth";
import {createReminderRound,markReminderSent,getReminderRound,reminderHistory,reminderEmailHistory,previewActivityReminders} from "@/lib/participation/activity-reminder-api";
vi.mock("aws-amplify/auth",()=>({fetchAuthSession:vi.fn()}));
beforeEach(()=>{
  vi.stubEnv("NEXT_PUBLIC_API_BASE_URL","http://localhost:8081");
  vi.mocked(fetchAuthSession).mockResolvedValue({tokens:{accessToken:{toString:()=>"test-access"}}} as never);
});
afterEach(()=>{vi.unstubAllGlobals();vi.unstubAllEnvs();vi.resetAllMocks();});
it("creates a round and records a manual decision with separate explicit contracts",async()=>{
  const fetcher=vi.fn().mockImplementation(()=>Promise.resolve(new Response("{}",{status:200})));vi.stubGlobal("fetch",fetcher);
  await createReminderRound("org","program","command");
  await markReminderSent("org","program","round","person",false,2,"mark-command");
  expect(fetcher.mock.calls[0][0]).toMatch(/\/activity-reminders\/rounds$/);
  expect(fetcher.mock.calls[0][1]).toMatchObject({method:"POST",body:JSON.stringify({commandId:"command"}),cache:"no-store"});
  expect(fetcher.mock.calls[1][0]).toMatch(/\/rounds\/round\/participants\/person$/);
  expect(fetcher.mock.calls[1][1]).toMatchObject({method:"POST",body:JSON.stringify({commandId:"mark-command",sent:false,version:2})});
});
it("scopes all reads and their histories to the program with no caching",async()=>{
  const fetcher=vi.fn().mockImplementation(()=>Promise.resolve(new Response("{}",{status:200})));vi.stubGlobal("fetch",fetcher);
  await previewActivityReminders("org","program",1);await getReminderRound("org","program","round");
  await reminderHistory("org","program","round",2);await reminderEmailHistory("org","program",3);
  expect(fetcher.mock.calls.map(call=>call[0])).toEqual([
    "http://localhost:8081/api/v1/organizations/org/programs/program/activity-reminders?page=1",
    "http://localhost:8081/api/v1/organizations/org/programs/program/activity-reminders/rounds/round",
    "http://localhost:8081/api/v1/organizations/org/programs/program/activity-reminders/rounds/round/history?page=2",
    "http://localhost:8081/api/v1/organizations/org/programs/program/activity-reminders/email-history?page=3",
  ]);
  for(const call of fetcher.mock.calls)expect(call[1]).toMatchObject({method:"GET",cache:"no-store",headers:{Authorization:"Bearer test-access"}});
});
it("never sends a request without a session or retries an uncertain mutation",async()=>{
  const fetcher=vi.fn().mockRejectedValue(new TypeError("network"));vi.stubGlobal("fetch",fetcher);
  vi.mocked(fetchAuthSession).mockResolvedValue({} as never);
  await expect(createReminderRound("org","program","command")).rejects.toMatchObject({status:401});expect(fetcher).not.toHaveBeenCalled();
  vi.mocked(fetchAuthSession).mockResolvedValue({tokens:{accessToken:{toString:()=>"test-access"}}} as never);
  await expect(markReminderSent("org","program","round","person",true,0,"command")).rejects.toThrow("network");expect(fetcher).toHaveBeenCalledTimes(1);
});
