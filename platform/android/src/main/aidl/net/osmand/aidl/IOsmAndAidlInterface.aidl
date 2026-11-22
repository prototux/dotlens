// The part of OsmAnd's AIDL API NothingEven uses (decision D28), from OsmAnd's published definition:
// https://github.com/osmandapp/OsmAnd/blob/master/OsmAnd/src/net/osmand/aidl/IOsmAndAidlInterface.aidl
// (GPL-3.0, like NothingEven; read at commit b5c6593743cb58d31dcaba927989cbbfa9a3134e, 2026-11-22).
//
// A binder call is matched by its transaction code, which AIDL numbers by declaration order. Only the methods we
// call are declared, each with the explicit id of its position in OsmAnd's file (0-based, comments skipped), so
// the codes match without copying the 70 other methods and their parcelables. Re-count when OsmAnd changes the file.
package net.osmand.aidl;

import net.osmand.aidl.IOsmAndAidlCallback;
import net.osmand.aidl.navigation.ANavigationUpdateParams;
import net.osmand.aidl.navigation.NavigateParams;
import net.osmand.aidl.navigation.StopNavigationParams;

interface IOsmAndAidlInterface {
    // Position 31 in OsmAnd's file.
    boolean navigate(in NavigateParams params) = 31;

    // Position 38.
    boolean stopNavigation(in StopNavigationParams params) = 38;

    // Position 65. Returns the callback id, or -1 when OsmAnd refuses (the user has not enabled this app under
    // OsmAnd's connected apps). With subscribeToUpdates = false and that id it unregisters.
    long registerForNavigationUpdates(in ANavigationUpdateParams params, IOsmAndAidlCallback callback) = 65;
}
