package tr.curu.peaqsender;
public final class WorkspaceProtocol {
    public static final String DESCRIPTOR="tr.curu.peaqsender.WorkspaceBridge";
    public static final int SURFACES=1,DISPLAYS=2,ACTIVE=3,CLOSED=4;
    public static final String INPUT_DESCRIPTOR="tr.curu.peaqsender.WorkspaceInput";
    public static final int POINTER=10,KEY=11,TEXT=12;
    /** KVM (K0): mouse = action,x,y,buttonState,actionButton,vscroll,hscroll; keyEvent = action,keyCode,metaState,repeat,deviceId,scanCode. */
    public static final int MOUSE=13,KEY_EVENT=14;
    /** 0.62: phone panel power (1 on, 0 off) while the workspaces keep running; the helper restores it on session end. */
    public static final int PHONE_SCREEN=15;
    /** Provider methods: BRIDGE throws when no session is open; WAIT never throws and also carries the shutdown request. */
    public static final String BRIDGE="bridge",WAIT="wait",EXTRA_BRIDGE="bridge",EXTRA_SHUTDOWN="shutdown";
}
