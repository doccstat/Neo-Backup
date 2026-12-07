/* SPDX-License-Identifier: AGPL-3.0-or-later */
package org.neobackup.profilefixture;

import android.app.Activity;
import android.os.Bundle;
import java.io.File;

/** Let Android provision each test user's directories and ownership. */
public final class Prepare extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        for (File dir : new File[] {getFilesDir(), createDeviceProtectedStorageContext().getFilesDir(),
                getExternalFilesDir(null), getObbDir(), getExternalMediaDirs()[0]}) {
            if (dir == null || (!dir.isDirectory() && !dir.mkdirs()))
                throw new IllegalStateException("Cannot create fixture directory: " + dir);
        }
        finish();
    }
}
