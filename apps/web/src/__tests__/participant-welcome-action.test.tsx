import {afterEach,beforeEach,expect,it,vi} from "vitest";
import {cleanup,fireEvent,render,screen,waitFor} from "@testing-library/react";
import {ParticipantWelcomeAction} from "@/components/participation/participant-welcome-action";
import {getWelcomeAvailability,resendParticipantWelcome,type Enrollment} from "@/lib/participation/participation-api";
vi.mock("@/lib/participation/participation-api",()=>({getWelcomeAvailability:vi.fn(),resendParticipantWelcome:vi.fn(),participationErrorMessage:()=>"No se pudo enviar."}));
const person:Enrollment={id:"e",organizationId:"org",programId:"p",status:"INVITED",participant:{userId:"u",membershipId:"m",email:"person@example.test",firstName:"Ana",lastName:"Prueba"},invitation:{id:"i",role:"COLLABORATOR",status:"PENDING",deliveryStatus:"SENT",expiresAt:null}};
beforeEach(()=>{vi.mocked(getWelcomeAvailability).mockResolvedValue({available:true});vi.mocked(resendParticipantWelcome).mockResolvedValue(person);});
afterEach(()=>{cleanup();vi.resetAllMocks();});
it("requires confirmation and allows another completed resend immediately",async()=>{
 const saved=vi.fn();render(<ParticipantWelcomeAction enrollment={person} onSaved={saved}/>);
 for(let i=0;i<2;i++){
  fireEvent.click(await screen.findByRole("button",{name:"Reenviar correo de bienvenida"}));
  expect(screen.getByText(/contraseña temporal/)).toBeTruthy();
  expect(resendParticipantWelcome).toHaveBeenCalledTimes(i);
  fireEvent.click(screen.getByRole("button",{name:"Confirmar envío de bienvenida"}));
  await waitFor(()=>expect(saved).toHaveBeenCalledTimes(i+1));
 }
 expect(resendParticipantWelcome).toHaveBeenCalledWith("org","p","e",expect.any(AbortSignal));
});
it("offers the first individual welcome and cancel sends nothing",async()=>{
 render(<ParticipantWelcomeAction enrollment={{...person,invitation:{...person.invitation!,status:"DRAFT",deliveryStatus:"PENDING"}}} onSaved={vi.fn()}/>);
 fireEvent.click(await screen.findByRole("button",{name:"Enviar correo de bienvenida"}));
 fireEvent.click(screen.getByRole("button",{name:"Cancelar"}));expect(resendParticipantWelcome).not.toHaveBeenCalled();
});
it("hides the action after Cognito reports a definitive password",async()=>{
 render(<ParticipantWelcomeAction enrollment={person} onSaved={vi.fn()}/>);
 await screen.findByRole("button",{name:"Reenviar correo de bienvenida"});
 vi.mocked(getWelcomeAvailability).mockResolvedValue({available:false});fireEvent(window,new Event("focus"));
 await waitFor(()=>expect(screen.queryByRole("button")).toBeNull());
});
it("does not report an unconfirmed provider result as a successful welcome",async()=>{
 const saved=vi.fn();vi.mocked(resendParticipantWelcome).mockResolvedValue({...person,invitation:{...person.invitation!,deliveryStatus:"FAILED"}});
 render(<ParticipantWelcomeAction enrollment={person} onSaved={saved}/>);
 fireEvent.click(await screen.findByRole("button",{name:"Reenviar correo de bienvenida"}));
 fireEvent.click(screen.getByRole("button",{name:"Confirmar envío de bienvenida"}));
 expect(await screen.findByText(/proveedor no confirmó/)).toBeTruthy();expect(saved).not.toHaveBeenCalled();
 expect(screen.getByRole<HTMLButtonElement>("button",{name:"Reenviar correo de bienvenida"}).disabled).toBe(true);
});
