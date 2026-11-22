// From OsmAnd's published definition (GPL-3.0):
// https://github.com/osmandapp/OsmAnd/blob/master/OsmAnd/src/net/osmand/aidl/IOsmAndAidlCallback.aidl
// Only the navigation-update method is declared, with the explicit id of its position there (4): OsmAnd calls
// the others only for registrations we never make.
package net.osmand.aidl;

import net.osmand.aidl.navigation.ADirectionInfo;

interface IOsmAndAidlCallback {
    void updateNavigationInfo(in ADirectionInfo directionInfo) = 4;
}
