package top.niunaijun.blackbox.fake.delegate;

import android.app.IBinderSession;
import android.app.IServiceConnection;
import android.content.ComponentName;
import android.content.Intent;
import android.os.IBinder;
import android.os.RemoteException;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import black.android.app.BRIServiceConnectionO;
import top.niunaijun.blackbox.utils.compat.BuildCompat;

public class ServiceConnectionDelegate extends IServiceConnection.Stub {
    private static final Map<IBinder, ServiceConnectionDelegate> sServiceConnectDelegate = new ConcurrentHashMap<>();
    private final IServiceConnection mConn;
    private final ComponentName mComponentName;

    private ServiceConnectionDelegate(IServiceConnection mConn, ComponentName targetComponent) {
        this.mConn = mConn;
        this.mComponentName = targetComponent;
    }

    public static ServiceConnectionDelegate getDelegate(IBinder iBinder) {
        return iBinder == null ? null : sServiceConnectDelegate.get(iBinder);
    }

    public static IServiceConnection createProxy(IServiceConnection base, Intent intent) {
        final IBinder iBinder = base.asBinder();
        ServiceConnectionDelegate delegate = sServiceConnectDelegate.get(iBinder);
        if (delegate == null) {
            try {
                iBinder.linkToDeath(new IBinder.DeathRecipient() {
                    @Override
                    public void binderDied() {
                        sServiceConnectDelegate.remove(iBinder);
                        iBinder.unlinkToDeath(this, 0);
                    }
                }, 0);
            } catch (RemoteException e) {
                e.printStackTrace();
            }
            delegate = new ServiceConnectionDelegate(base, intent != null ? intent.getComponent() : null);
            sServiceConnectDelegate.put(iBinder, delegate);
        }
        return delegate;
    }

    private ComponentName resolveComponent(ComponentName name) {
        return mComponentName != null ? mComponentName : name;
    }

    private boolean invokeConnected4(ComponentName target, IBinder service, IBinderSession session, boolean dead) {
        if (mConn == null) return true;
        try {
            Method m = mConn.getClass().getMethod(
                    "connected", ComponentName.class, IBinder.class, IBinderSession.class, boolean.class);
            m.setAccessible(true);
            m.invoke(mConn, target, service, session, dead);
            return true;
        } catch (NoSuchMethodException ignored) {
            return false;
        } catch (Throwable t) {
            t.printStackTrace();
            return true;
        }
    }

    private boolean invokeConnected3(ComponentName target, IBinder service, boolean dead) {
        if (mConn == null) return true;
        try {
            Method m = mConn.getClass().getMethod(
                    "connected", ComponentName.class, IBinder.class, boolean.class);
            m.setAccessible(true);
            m.invoke(mConn, target, service, dead);
            return true;
        } catch (NoSuchMethodException ignored) {
            // Fall through to BRIServiceConnectionO / 4-arg check
        } catch (Throwable t) {
            t.printStackTrace();
            return true;
        }
        try {
            BRIServiceConnectionO.get(mConn).connected(target, service, dead);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public void connected(ComponentName name, IBinder service) throws RemoteException {
        connected(name, service, false);
    }

    public void connected(ComponentName name, IBinder service, boolean dead) throws RemoteException {
        ComponentName target = resolveComponent(name);
        if (BuildCompat.isOreo()) {
            if (invokeConnected3(target, service, dead)) return;
            if (invokeConnected4(target, service, null, dead)) return;
        }
        if (mConn != null) {
            mConn.connected(target, service);
        }
    }

    // Android 15/16+ / OEM framework IServiceConnection overload with IBinderSession
    public void connected(ComponentName name, IBinder service, IBinderSession session, boolean dead) throws RemoteException {
        ComponentName target = resolveComponent(name);
        if (invokeConnected4(target, service, session, dead)) return;
        if (invokeConnected3(target, service, dead)) return;
        if (mConn != null) {
            mConn.connected(target, service);
        }
    }
}
