package io.github.chiyomeow.chiyogram.integrations.maps;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.os.Build;
import android.os.Looper;

import androidx.annotation.NonNull;

import com.google.android.gms.location.LocationCallback;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationResult;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.maps.LocationSource;

public class ChiyoLocationSource implements LocationSource {
    private boolean checkPermission = true;
    private final Context context;
    private OnLocationChangedListener onLocationChangedListener;
    private final LocationCallback callback = new LocationCallback() {
        @Override
        public void onLocationResult(@NonNull LocationResult locationResult) {
            super.onLocationResult(locationResult);
            if (onLocationChangedListener != null) {
                Location location = locationResult.getLastLocation();
                if (location != null) {
                    LocationTransformHelper.transform(location);
                    onLocationChangedListener.onLocationChanged(location);
                }
            }
        }
    };

    public ChiyoLocationSource(Context context) {
        this.context = context;
    }

    @Override
    public void activate(@NonNull OnLocationChangedListener onLocationChangedListener) {
        if (checkPermission && Build.VERSION.SDK_INT >= 23) {
            if (context instanceof Activity) {
                checkPermission = false;
                Activity activity = (Activity) context;
                if (activity.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                    activity.requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION}, 2);
                    return;
                }
            }
        }
        LocationRequest locationRequest = LocationRequest.create();
        locationRequest.setPriority(LocationRequest.PRIORITY_HIGH_ACCURACY);
        locationRequest.setInterval(0);
        locationRequest.setFastestInterval(0);
        LocationServices.getFusedLocationProviderClient(context).requestLocationUpdates(locationRequest, callback, Looper.getMainLooper());
        this.onLocationChangedListener = onLocationChangedListener;
    }

    @Override
    public void deactivate() {
        LocationServices.getFusedLocationProviderClient(context).removeLocationUpdates(callback);
    }
}
