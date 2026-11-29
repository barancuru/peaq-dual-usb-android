package tr.curu.peaqsender;

import java.util.Arrays;
import java.util.Collections;

public final class WorkspaceUsbTargetsTest {
    private static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
    public static void main(String[] args) {
        String a="/dev/bus/usb/001/003",b="/dev/bus/usb/001/004";
        WorkspaceUsbTargets kept=WorkspaceUsbTargets.choose(b,a,Arrays.asList(a,b));
        require(kept!=null && kept.first.equals(b) && kept.second.equals(a) && !kept.automatic,"requested order kept");
        WorkspaceUsbTargets moved=WorkspaceUsbTargets.choose(a,b,Arrays.asList("/dev/bus/usb/001/006","/dev/bus/usb/001/005"));
        require(moved!=null && moved.first.endsWith("005") && moved.second.endsWith("006") && moved.automatic,"auto path order");
        WorkspaceUsbTargets none=WorkspaceUsbTargets.choose(null,null,Arrays.asList(b,a));
        require(none!=null && none.first.equals(a) && none.automatic,"no request");
        require(WorkspaceUsbTargets.choose(a,b,Collections.singletonList(a))==null,"one panel");
        require(WorkspaceUsbTargets.choose(a,b,Arrays.asList(a,b,"/dev/bus/usb/001/005"))!=null,"requested pair among three");
        require(WorkspaceUsbTargets.choose(a,"x",Arrays.asList(a,b,"/dev/bus/usb/001/005"))==null,"three ambiguous");
        require(WorkspaceUsbTargets.choose(a,a,Arrays.asList(a,b))!=null && WorkspaceUsbTargets.choose(a,a,Arrays.asList(a,b)).automatic,"same requested");
        require(WorkspaceUsbTargets.choose(null,null,Arrays.asList(a,a))==null,"duplicate");
        System.out.println("PASS: requested pair, auto path order, one/three/duplicate panels rejected");
    }
}
