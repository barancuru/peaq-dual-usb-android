package tr.curu.peaqsender;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * Chooses the A/B USB paths. Both panels report the same serial, so only the bus path can tell them apart.
 * Requested paths win when both are still attached; otherwise the two attached panels are taken in path order.
 * Path order is not a physical guarantee: the operator must confirm which panel is A after a replug.
 */
public final class WorkspaceUsbTargets {
    public final String first, second;
    public final boolean automatic;
    private WorkspaceUsbTargets(String a, String b, boolean auto){first=a;second=b;automatic=auto;}

    /** Returns null unless exactly two distinct panel paths can be chosen. */
    public static WorkspaceUsbTargets choose(String requestedFirst, String requestedSecond, Collection<String> attachedPanels) {
        List<String> attached=new ArrayList<>(attachedPanels);
        if(requestedFirst!=null && requestedSecond!=null && !requestedFirst.equals(requestedSecond)
            && attached.contains(requestedFirst) && attached.contains(requestedSecond))
            return new WorkspaceUsbTargets(requestedFirst,requestedSecond,false);
        if(attached.size()!=2 || attached.get(0).equals(attached.get(1)))return null;
        Collections.sort(attached);
        return new WorkspaceUsbTargets(attached.get(0),attached.get(1),true);
    }
}
