import {afterEach,beforeEach,describe,expect,it,vi} from "vitest";
import {cleanup,fireEvent,render,screen,waitFor} from "@testing-library/react";
import {OrganizationLogoPanel} from "@/components/organizations/organization-logo-panel";
const api=vi.hoisted(()=>vi.fn());
vi.mock("@/lib/organizations/organization-logo-api",()=>({organizationLogo:api}));
beforeEach(()=>{
  api.mockReset();
  vi.stubGlobal("URL",class extends URL {
    static createObjectURL(){return "blob:logo-test";}
    static revokeObjectURL(){}
  });
});
afterEach(()=>{cleanup();vi.unstubAllGlobals();});

describe("Organization logo settings",()=>{
  it("loads only when opened and saves a selected logo for the selected organization",async()=>{
    api.mockResolvedValueOnce({logoUrl:null}).mockResolvedValueOnce({logoUrl:"https://logos.example.test/saved.png"});
    render(<OrganizationLogoPanel organizationId="org-a"/>);
    expect(api).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button",{name:"Logo de la organización"}));
    await screen.findByText(/Sin logo/);
    const file=new File(["image"],"logo.png",{type:"image/png"});
    fireEvent.change(screen.getByLabelText("Logo de la organización (opcional)"),{target:{files:[file]}});
    fireEvent.click(screen.getByRole("button",{name:"Guardar logo"}));
    await screen.findByText(/Logo guardado/);
    expect(api.mock.calls[1][0]).toBe("org-a");
    expect(api.mock.calls[1][1]).toBe(file);
    expect(screen.getByAltText("Logo actual de la organización").getAttribute("src")).toBe("https://logos.example.test/saved.png");
  });
  it("rejects files outside the image formats and size limit without sending them",async()=>{
    api.mockResolvedValue({logoUrl:null});
    render(<OrganizationLogoPanel organizationId="org-a"/>);
    fireEvent.click(screen.getByRole("button",{name:"Logo de la organización"}));
    await screen.findByText(/Sin logo/);
    fireEvent.change(screen.getByLabelText("Logo de la organización (opcional)"),{target:{files:[new File(["<svg/>"],"bad.svg",{type:"image/svg+xml"})]}});
    expect(screen.getByRole("alert").textContent).toContain("PNG o JPG");
    expect(screen.getByRole("button",{name:"Guardar logo"}).hasAttribute("disabled")).toBe(true);
    expect(api).toHaveBeenCalledOnce();
  });
  it("cancels loading on unmount",async()=>{
    api.mockImplementation(()=>new Promise(()=>{}));
    const view=render(<OrganizationLogoPanel organizationId="org-a"/>);
    fireEvent.click(screen.getByRole("button",{name:"Logo de la organización"}));
    await waitFor(()=>expect(api).toHaveBeenCalledOnce());
    const signal=api.mock.calls[0][2];
    view.unmount();
    expect(signal.aborted).toBe(true);
  });
});
