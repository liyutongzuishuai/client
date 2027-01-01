package android.content.pm;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;

/**
 * Compile-time stub of the hidden framework {@code IPackageManager} interface.
 * <p>
 * Only the methods used by the app are declared. The class is never packaged into the APK
 * (it is a {@code compileOnly} dependency); at runtime the real framework class from the
 * boot classpath is resolved, so the declarations here just have to match the framework
 * signatures.
 */
public interface IPackageManager extends IInterface {
    IPackageInstaller getPackageInstaller() throws RemoteException;

    abstract class Stub extends Binder implements IPackageManager {
        public static IPackageManager asInterface(IBinder obj) {
            throw new UnsupportedOperationException("Stub");
        }
    }
}
