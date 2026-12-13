package in.rupeeraid.mobile;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class AppUpdateTest {
    private JSONObject manifest() throws Exception {
        return new JSONObject().put("packageName","in.rupeeraid.mobile").put("versionName","2.2.2")
            .put("versionCode",39).put("size",1640).put("sha256",new String(new char[64]).replace('\0','a'));
    }

    @Test public void versionCodeDetectsNewBuildsWithSamePublicVersion() throws Exception {
        AppUpdate.Release release=new AppUpdate.Release(manifest());
        assertTrue(release.isNewerThan(38));
        assertFalse(release.isNewerThan(39));
        assertFalse(release.isNewerThan(40));
    }

    @Test public void rejectsMismatchedPackagesAndInvalidDownloadMetadata() throws Exception {
        assertThrows(java.io.IOException.class,()->new AppUpdate.Release(manifest().put("packageName","other.app")));
        assertThrows(java.io.IOException.class,()->new AppUpdate.Release(manifest().put("sha256","wrong")));
        assertThrows(java.io.IOException.class,()->new AppUpdate.Release(manifest().put("size",26*1024*1024)));
    }
}
