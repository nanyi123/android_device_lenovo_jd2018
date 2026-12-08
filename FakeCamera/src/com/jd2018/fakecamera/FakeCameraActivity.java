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

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class FakeCameraActivity extends Activity {
    private static final int REQ_PICK_PHOTO = 1001;

    private Switch mSwitchEnable;
    private TextView mTvStatus;
    private TextView mTvSelectedCount;
    private ImageView mIvPreview;
    private EditText mEtSearch;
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
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_fake_camera);
        setTitle(R.string.fake_camera_title);

        mSwitchEnable = findViewById(R.id.switch_enable);
        mTvStatus = findViewById(R.id.tv_status);
        mTvSelectedCount = findViewById(R.id.tv_selected_count);
        mIvPreview = findViewById(R.id.iv_preview);
        mEtSearch = findViewById(R.id.et_search);
        mLvApps = findViewById(R.id.lv_apps);

        mSelectedPackages = FakeCameraHelper.getTargetPackages(this);
        mSwitchEnable.setChecked(FakeCameraHelper.isEnabled(this));

        refreshPhotoPreview();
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

        Button btnPick = findViewById(R.id.btn_pick_photo);
        btnPick.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("image/*");
            startActivityForResult(intent, REQ_PICK_PHOTO);
        });

        Button btnApply = findViewById(R.id.btn_apply);
        btnApply.setOnClickListener(v -> saveAndApply());

        updateSelectedCount();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_PHOTO && resultCode == RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri != null) {
                new Thread(() -> {
                    boolean ok = FakeCameraHelper.savePhotoFromUri(FakeCameraActivity.this, uri);
                    runOnUiThread(() -> {
                        if (ok) {
                            refreshPhotoPreview();
                            Toast.makeText(FakeCameraActivity.this,
                                    R.string.fake_camera_photo_loaded, Toast.LENGTH_SHORT).show();
                        } else {
                            Toast.makeText(FakeCameraActivity.this,
                                    R.string.fake_camera_photo_failed, Toast.LENGTH_SHORT).show();
                        }
                    });
                }).start();
            }
        }
    }

    private void refreshPhotoPreview() {
        File f = FakeCameraHelper.getPhotoFile(this);
        if (f.exists() && f.length() > 0) {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = 4;
            Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
            mIvPreview.setImageBitmap(bmp);
            mTvStatus.setText(R.string.fake_camera_photo_ready);
        } else {
            mIvPreview.setImageDrawable(null);
            mTvStatus.setText(R.string.fake_camera_photo_missing);
        }
    }

    private void saveAndApply() {
        boolean enabled = mSwitchEnable.isChecked();
        if (enabled && !FakeCameraHelper.getPhotoFile(this).exists()) {
            Toast.makeText(this, R.string.fake_camera_photo_missing, Toast.LENGTH_SHORT).show();
            return;
        }
        FakeCameraHelper.saveConfig(this, enabled, mSelectedPackages);
        boolean ok = FakeCameraHelper.applyToCameraService(this);
        Toast.makeText(this,
                ok ? R.string.fake_camera_applied : R.string.fake_camera_apply_failed,
                Toast.LENGTH_SHORT).show();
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
            ((CheckBox) v.findViewById(R.id.cb_selected))
                    .setChecked(mSelectedPackages.contains(item.packageName));
            return v;
        }
    }
}
