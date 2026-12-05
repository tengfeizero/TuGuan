# 图管（TuGuan）

一个完全本地、注重隐私的安卓私密图片管理 App。把手机文件目录里的图片"移动"进 App 私有空间并加密保存，其他应用和系统相册将无法读取。

## 功能

- **安全导入**：从系统文件选择器多选图片，写入加密文件成功后才删除原文件
- **加密存储**：AES-256-GCM，密钥由 Android Keystore 保管，明文不落盘
- **应用锁**：文本密码 / 九宫格手势 / 指纹（生物识别），支持后台自动锁定
- **图片管理**：微信风格列表、缩略图预览、按原始尺寸查看并支持拖动、幻灯片播放
- **重命名 / 删除 / 导出**：导出时解密为原图写到你选择的位置
- **界面配色**：参考微信的设计思路，浅灰背景 + 白色列表 + 微信绿强调色

## 技术栈

原生 Kotlin + Jetpack Compose，minSdk 26（Android 8.0+），targetSdk 35。无网络权限、无第三方 SDK、无广告、无统计。

## 构建

本地：用 Android Studio（JDK 17）打开本目录，Sync 后运行到设备；或执行

```bash
./gradlew assembleDebug
```

产物位于 `app/build/outputs/apk/debug/app-debug.apk`。

云打包：仓库已配置 GitHub Actions（`.github/workflows/android.yml`），push 后在 Actions 的 `Build TuGuan APK` 运行中下载 `tuguan-debug-apk` 产物即可。

## 使用说明

首次启动会要求设置至少一种解锁方式（文本密码或手势；开启指纹前必须先有前两者之一作为备用）。设置完成后即可导入图片。

## 数据存储

所有数据都在 App 私有目录 `/data/data/com.tuguan.privategallery/`，不写入公共存储、不插入 MediaStore：

- `files/images/<UUID>.enc` — 加密后的图片（非图片格式）
- `files/metadata.json` — 图片索引与显示名
- `shared_prefs/tuguan_lock_prefs.xml` — 密码哈希与锁屏配置（无明文密码）
- 解密密钥保存在 Android Keystore，不在文件系统中

## 注意事项

- 密码只存在本机且不可找回；忘记密码只能清除应用数据，而那会同时删除已导入的图片。
- 卸载 App 会一并删除私有图片和 Keystore 密钥，卸载前请先导出。
- 导出的图片是解密副本，其他应用可读，请自行保管。

## License

[MIT](LICENSE)
