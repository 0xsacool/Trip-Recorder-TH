package org.triprecorderng;
final class SharedMotionControllerTest {
    static void check(boolean b) { if (!b) throw new AssertionError(); }
    public static void main(String[] args) {
        SharedMotionController.NavigationBudget budget = new SharedMotionController.NavigationBudget();
        budget.begin();
        check(budget.frame(1000) && budget.frame(1016) && budget.frame(1049));
        check(!budget.frame(1082) && !budget.available(11081) && budget.available(11082));
        budget.begin();
        check(budget.frame(11082) && budget.frame(11098));
        for (SharedMotionController.Mode mode : SharedMotionController.Mode.values()) {
            check(!SharedMotionController.animateTabSelection(mode, true, true));
            check(!SharedMotionController.animateTabSelection(mode, false, false));
            check(SharedMotionController.animateTabSelection(mode, false, true) == (mode == SharedMotionController.Mode.FULL));
            SharedMotionController m = new SharedMotionController();
            m.begin(100, mode, 0, true);
            check(m.active() == (mode != SharedMotionController.Mode.OFF));
            m.frame(101, 1, true); check(!m.active());
            m.begin(102, mode, 0, true); check(!m.active());
        }
        SharedMotionController m = new SharedMotionController();
        m.begin(100, SharedMotionController.Mode.FULL, 0, true);
        check(m.frame(500,0,true)>0);
        check(m.frame(1300,0,true)==0 && !m.active());
        m = new SharedMotionController();
        m.begin(100, SharedMotionController.Mode.REDUCED, Double.NaN, true);
        check(!m.active());
        m = new SharedMotionController();
        m.begin(100, SharedMotionController.Mode.REDUCED, 0, false);
        check(!m.active());
        m = new SharedMotionController();
        m.begin(100, SharedMotionController.Mode.REDUCED, 0, true);
        check(m.frame(749,0,true)>0);
        check(m.frame(750,0,true)==0 && !m.active());
        check(m.powerAccent(1000, SharedMotionController.Mode.FULL, 100)==0);
        check(m.powerActive());
        check(m.powerAccent(1090, SharedMotionController.Mode.FULL, 100)==.5f);
        check(m.powerAccent(1180, SharedMotionController.Mode.FULL, 100)==1);
        check(!m.powerActive());
        check(m.powerAccent(1181, SharedMotionController.Mode.OFF, 100)==0);
        check(!m.powerActive());
        m.powerAccent(1200, SharedMotionController.Mode.REDUCED, -50);
        check(m.powerAccent(1300, SharedMotionController.Mode.REDUCED, -50)==.5f);
        check(m.powerAccent(1301, SharedMotionController.Mode.REDUCED, Double.NaN)==0);
        check(!m.powerActive());
    }
}
