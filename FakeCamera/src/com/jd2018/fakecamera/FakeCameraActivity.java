/*
 * Copyright (c) 2026 The crDroid Android Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.jd2018.fakecamera;

import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.color.DynamicColors;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class FakeCameraActivity extends AppCompatActivity {
    private static final int REQ_PICK_PHOTO = 1001;
    private static final int REQ_PICK_VIDEO = 1002;

    private MaterialSwitch mSwitchEnable;
    private TextView mTvStatus;
    private TextView mTvSelectedCount;
    private ImageView mIvPreview;
    private TextInputEditText mEtSearch;
    private ListView mLvApps;

    private final List<AppItem> mAllApps = new ArrayList<>();
    private final List<AppItem> mFilteredApps = new ArrayList<>();
    private Set<String> mSelectedPackages;
    private AppAdapter mAdapter;

    private static class AppItem {
        final String packageName;
        final String label;
        final Drawable icon;

        AppItem(String packageName, String label, Drawable icon) {
            this.packageName = packageName;
            this.label = label;
            this.icon = icon;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        DynamicColors.applyToActivityIfAvailable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_fake_camera);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        toolbar.setNavigationOnClickListener(v -> finish());

        mSwitchEnable = findViewById(R.id.switch_enable);
        mTvStatus = findViewById(R.id.tv_status);
        mTvSelectedCount = findViewById(R.id.tv_selected_count);
        mIvPreview = findViewById(R.id.iv_preview);
        mEtSearch = findViewById(R.id.et_search);
        mLvApps = findViewById(R.id.lv_apps);

        mSelectedPackages = FakeCameraHelper.getTargetPackages(this);
        mSwitchEnable.setChecked(FakeCameraHelper.isEnabled(this));
        mSwitchEnable.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!buttonView.isShown()) return;
            if (!isChecked) {
                FakeCameraHelper.saveConfig(this, false, mSelectedPackages);
                new Thread(() -> FakeCameraHelper.disableInCameraService(FakeCameraActivity.this)).start();
                return;
            }
            File active = FakeCameraHelper.getActiveMediaFile(this);
            if (!active.exists() || active.length() == 0) {
                mSwitchEnable.setChecked(false);
                Toast.makeText(this, R.string.fake_camera_photo_missing, Toast.LENGTH_SHORT).show();
                return;
            }
            FakeCameraHelper.saveConfig(this, true, mSelectedPackages);
            new Thread(() -> {
                boolean ok = FakeCameraHelper.applyToCameraService(FakeCameraActivity.this);
                runOnUiThread(() -> Toast.makeText(FakeCameraActivity.this,
                        ok ? R.string.fake_camera_applied : R.string.fake_camera_apply_failed,
                        Toast.LENGTH_SHORT).show());
            }).start();
        });

        refreshMediaPreview();
        loadInstalledApps();

        mAdapter = new AppAdapter();
        mLvApps.setAdapter(mAdapter);
        mLvApps.setOnItemClickListener((parent, view, position, id) -> {
            AppItem item = mFilteredApps.get(position);
            if (mSelectedPackages.contains(item.packageName)) {
                mSelectedPackages.remove(item.packageName);
            } else {
                mSelectedPackages.add(item.packageName);
            }
            mAdapter.notifyDataSetChanged();
            updateSelectedCount();
        });

        mEtSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                filterApps(s != null ? s.toString() : "");
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        MaterialButton btnPickPhoto = findViewById(R.id.btn_pick_photo);
        btnPickPhoto.setOnClickListener(v -> launchPicker("image/*", REQ_PICK_PHOTO));

        MaterialButton btnPickVideo = findViewById(R.id.btn_pick_video);
        btnPickVideo.setOnClickListener(v -> launchPicker("video/*", REQ_PICK_VIDEO));

        MaterialButton btnApply = findViewById(R.id.btn_apply);
        btnApply.setOnClickListener(v -> saveAndApply());

        updateSelectedCount();
    }

    private void launchPicker(String mime, int reqCode) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(mime);
        startActivityForResult(intent, reqCode);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        if (requestCode == REQ_PICK_PHOTO) {
            new Thread(() -> {
                boolean ok = FakeCameraHelper.savePhotoFromUri(FakeCameraActivity.this, uri);
                runOnUiThread(() -> {
                    if (ok) {
                        refreshMediaPreview();
                        Toast.makeText(FakeCameraActivity.this,
                                R.string.fake_camera_photo_loaded, Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(FakeCameraActivity.this,
                                R.string.fake_camera_photo_failed, Toast.LENGTH_SHORT).show();
                    }
                });
            }).start();
        } else if (requestCode == REQ_PICK_VIDEO) {
            new Thread(() -> {
                int rc = FakeCameraHelper.saveVideoFromUri(FakeCameraActivity.this, uri);
                runOnUiThread(() -> {
                    if (rc == 0) {
                        refreshMediaPreview();
                        Toast.makeText(FakeCameraActivity.this,
                                R.string.fake_camera_video_loaded, Toast.LENGTH_SHORT).show();
                    } else if (rc == -2) {
                        Toast.makeText(FakeCameraActivity.this,
                                R.string.fake_camera_video_too_large, Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(FakeCameraActivity.this,
                                R.string.fake_camera_photo_failed, Toast.LENGTH_SHORT).show();
                    }
                });
            }).start();
        }
    }

    private void refreshMediaPreview() {
        File active = FakeCameraHelper.getActiveMediaFile(this);
        if (active.exists() && active.length() > 0) {
            Bitmap bmp = FakeCameraHelper.loadPreviewThumbnail(this);
            mIvPreview.setImageBitmap(bmp);
            mTvStatus.setText(FakeCameraHelper.getMediaType(this) == FakeCameraHelper.MEDIA_VIDEO
                    ? R.string.fake_camera_video_ready
                    : R.string.fake_camera_photo_ready);
        } else {
            mIvPreview.setImageDrawable(null);
            mTvStatus.setText(R.string.fake_camera_photo_missing);
        }
    }

    private void saveAndApply() {
        boolean enabled = mSwitchEnable.isChecked();
        File active = FakeCameraHelper.getActiveMediaFile(this);
        if (enabled && (!active.exists() || active.length() == 0)) {
            Toast.makeText(this, R.string.fake_camera_photo_missing, Toast.LENGTH_SHORT).show();
            return;
        }
        FakeCameraHelper.saveConfig(this, enabled, mSelectedPackages);
        new Thread(() -> {
            boolean ok = FakeCameraHelper.applyToCameraService(FakeCameraActivity.this);
            runOnUiThread(() -> Toast.makeText(FakeCameraActivity.this,
                    ok ? R.string.fake_camera_applied : R.string.fake_camera_apply_failed,
                    Toast.LENGTH_SHORT).show());
        }).start();
    }

    private void loadInstalledApps() {
        PackageManager pm = getPackageManager();
        List<ApplicationInfo> infos = pm.getInstalledApplications(0);
        mAllApps.clear();
        for (ApplicationInfo info : infos) {
            boolean isSystem = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            boolean hasLauncher = pm.getLaunchIntentForPackage(info.packageName) != null;
            if (!isSystem || hasLauncher) {
                String label = info.loadLabel(pm).toString();
                mAllApps.add(new AppItem(info.packageName, label, info.loadIcon(pm)));
            }
        }
        Collections.sort(mAllApps, (a, b) -> {
            boolean sa = mSelectedPackages.contains(a.packageName);
            boolean sb = mSelectedPackages.contains(b.packageName);
            if (sa != sb) return sa ? -1 : 1;
            return a.label.compareToIgnoreCase(b.label);
        });
        filterApps("");
    }

    private void filterApps(String query) {
        String q = query.trim().toLowerCase(Locale.ROOT);
        mFilteredApps.clear();
        for (AppItem item : mAllApps) {
            if (q.isEmpty()
                    || item.label.toLowerCase(Locale.ROOT).contains(q)
                    || item.packageName.toLowerCase(Locale.ROOT).contains(q)) {
                mFilteredApps.add(item);
            }
        }
        if (mAdapter != null) {
            mAdapter.notifyDataSetChanged();
        }
    }

    private void updateSelectedCount() {
        mTvSelectedCount.setText(getString(R.string.fake_camera_selected_count,
                mSelectedPackages.size()));
    }

    private class AppAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return mFilteredApps.size();
        }

        @Override
        public Object getItem(int position) {
            return mFilteredApps.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView;
            if (v == null) {
                v = LayoutInflater.from(FakeCameraActivity.this)
                        .inflate(R.layout.item_fake_camera_app, parent, false);
            }
            AppItem item = mFilteredApps.get(position);
            ((ImageView) v.findViewById(R.id.iv_icon)).setImageDrawable(item.icon);
            ((TextView) v.findViewById(R.id.tv_app_name)).setText(item.label);
            ((TextView) v.findViewById(R.id.tv_pkg_name)).setText(item.packageName);
            ((MaterialCheckBox) v.findViewById(R.id.cb_selected))
                    .setChecked(mSelectedPackages.contains(item.packageName));
            return v;
        }
    }
}
