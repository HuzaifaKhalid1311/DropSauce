/*
 * Copyright 2024 Mihon Open Source Project
 * Copyright 2015-2024 Javier Tomás
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * The file contains code originally licensed under the MIT license:
 *
 * Copyright (c) 2024 Zachary Wander
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 *
 * Changed for DropSauce; the original is Mihon's ShellInterface.kt.
 */

package org.koitharu.kotatsu.extensions.install.shizuku

import android.annotation.SuppressLint
import android.content.IntentSender
import android.content.pm.PackageInstaller
import android.content.res.AssetFileDescriptor
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import rikka.shizuku.SystemServiceHelper
import java.io.OutputStream
import kotlin.system.exitProcess

/**
 * Runs with Shizuku's shell identity. This class is instantiated as a Shizuku user service,
 * not as an Android manifest service.
 */
class ShizukuInstallerService : IShizukuInstallerService.Stub() {

	@SuppressLint("PrivateApi")
	override fun install(
		apk: AssetFileDescriptor,
		userId: Int,
		expectedPackage: String,
		installerPackage: String,
		statusReceiver: IntentSender,
	) {
		val packageManager = Class.forName("android.content.pm.IPackageManager\$Stub")
			.getMethod("asInterface", IBinder::class.java)
			.invoke(null, SystemServiceHelper.getSystemService("package"))
		val packageInstaller = Class.forName("android.content.pm.IPackageManager")
			.getMethod("getPackageInstaller")
			.invoke(packageManager)

		val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
			val installFlags = javaClass.getField("installFlags")
			installFlags.setInt(this, installFlags.getInt(this) or INSTALL_REPLACE_EXISTING)
			setAppPackageName(expectedPackage)
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
				setPackageSource(PackageInstaller.PACKAGE_SOURCE_STORE)
			}
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
				setInstallerPackageName(installerPackage)
			}
		}

		val sessionId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
			packageInstaller.javaClass.getMethod(
				"createSession",
				PackageInstaller.SessionParams::class.java,
				String::class.java,
				String::class.java,
				Int::class.java,
			).invoke(packageInstaller, params, installerPackage, installerPackage, userId) as Int
		} else {
			packageInstaller.javaClass.getMethod(
				"createSession",
				PackageInstaller.SessionParams::class.java,
				String::class.java,
				Int::class.java,
			).invoke(packageInstaller, params, installerPackage, userId) as Int
		}

		val session = packageInstaller.javaClass
			.getMethod("openSession", Int::class.java)
			.invoke(packageInstaller, sessionId)
		var committed = false
		try {
			session.javaClass.getMethod(
				"openWrite",
				String::class.java,
				Long::class.java,
				Long::class.java,
			).invoke(session, "extension.apk", 0L, apk.length)
				.let { it as ParcelFileDescriptor }
				.toOutputStream()
				.use { output ->
					apk.createInputStream().use { input -> input.copyTo(output) }
				}

			if (Build.VERSION.SDK_INT > Build.VERSION_CODES.O) {
				session.javaClass.getMethod("commit", IntentSender::class.java, Boolean::class.java)
					.invoke(session, statusReceiver, false)
			} else {
				session.javaClass.getMethod("commit", IntentSender::class.java)
					.invoke(session, statusReceiver)
			}
			committed = true
		} finally {
			if (!committed) {
				runCatching { session.javaClass.getMethod("abandon").invoke(session) }
			}
			runCatching { session.javaClass.getMethod("close").invoke(session) }
		}
	}

	override fun destroy() = exitProcess(0)

	@SuppressLint("PrivateApi")
	private fun ParcelFileDescriptor.toOutputStream(): OutputStream {
		val revocable = Class.forName("android.os.SystemProperties")
			.getMethod("getBoolean", String::class.java, Boolean::class.java)
			.invoke(null, "fw.revocable_fd", false) as Boolean
		return if (revocable) {
			ParcelFileDescriptor.AutoCloseOutputStream(this)
		} else {
			Class.forName("android.os.FileBridge\$FileBridgeOutputStream")
				.getConstructor(ParcelFileDescriptor::class.java)
				.newInstance(this) as OutputStream
		}
	}
}

private const val INSTALL_REPLACE_EXISTING = 0x00000002
