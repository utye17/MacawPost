# MacawPost（マコーポスト）作業ルール

## このプロジェクトについて
- Androidアプリ「マコーポスト」。パッケージ名は jp.utye.macawpost
- 家族向けのシンプルなSMBファイル転送アプリ。設計の正は Google Drive の設計書 v0.1.0（概要: 接続先プリセット＋初回ログインのみ、主機能は写真・動画のアップロード）
- 今回はフェーズ2（アップロード＋閲覧まわり）: 写真・動画のアップロードと共有内の閲覧機能を実装

## 作業の境界
- 変更はこのフォルダ（~/macawpost）の中だけ。~/wandybox や ~/owlive はバージョン・構成の参照として読むだけなら可（変更禁止）
- git の commit / push / tag は禁止（コミットはアメリがレビュー後に行う）。git status / diff の確認は可
- 秘密情報（パスワード、APIキー、鍵ファイル）を repo に入れない。パスワードをコード・ログに出力しない
- 実サーバーへのログイン試行はしない（接続処理の実装まで。実証は実機確認フェーズ）

## 技術ルール
- 言語は Kotlin、画面は Jetpack Compose、ビルドは Gradle (Kotlin DSL)
- バージョンは ~/owlive の実績に合わせる: AGP 8.7.3 / Kotlin 2.0.21 / Compose プラグイン 2.0.21 / Compose BOM 2025.10.00 / Gradle 8.9 / compileSdk・targetSdk 35
- minSdk は 26
- SMBライブラリは SMBJ（com.hierynomus:smbj、Apache 2.0）
- APKファイル名は Gradle 側で制御する: macawpost-<バージョン>-<種別>-<日時>.apk（debug は yyyyMMddHHmm、release は yyyyMMdd、Asia/Tokyo）。~/wandybox の androidComponents の実装が手本
- Android SDK は ~/android-sdk（local.properties の sdk.dir はコミットしない）

## 報告
- 作業報告は日本語。詰まったら無理に進めず、状況を報告して止まること
