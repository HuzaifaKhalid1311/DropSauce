package org.koitharu.kotatsu.scrobbling.discord.data

import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException

/**
 * Raw Binder calls to the Social SDK RPC service of the Discord Android app.
 *
 * Discord documents Rich Presence through the installed Discord app (Social SDK 1.10+), but not the
 * Binder interface behind it, so the calls are written out by hand here. The service opens one
 * connection per application ID; the connection takes the same JSON frames as the desktop RPC
 * and answers through a callback binder.
 *
 * Protocol as implemented by Morphe (GPLv3), https://github.com/MorpheApp/morphe-patches/pull/5671
 * See https://docs.discord.com/developers/discord-social-sdk/development-guides/setting-rich-presence
 */
internal object DiscordAppIpc {

	const val DISCORD_PACKAGE = "com.discord"
	const val SERVICE_DESCRIPTOR = "com.discord.socialsdk.rpc.IDiscordRpcService"
	private const val CONNECTION_DESCRIPTOR = "com.discord.socialsdk.rpc.IDiscordRpcConnection"
	private const val CALLBACK_DESCRIPTOR = "com.discord.socialsdk.rpc.IDiscordRpcCallback"

	// Transaction codes follow the declaration order of each AIDL interface
	private const val SERVICE_OPEN_CONNECTION = IBinder.FIRST_CALL_TRANSACTION
	private const val CONNECTION_SEND = IBinder.FIRST_CALL_TRANSACTION
	private const val CONNECTION_CLOSE = IBinder.FIRST_CALL_TRANSACTION + 1
	private const val CALLBACK_MESSAGE = IBinder.FIRST_CALL_TRANSACTION
	private const val CALLBACK_CLOSED = IBinder.FIRST_CALL_TRANSACTION + 1

	private const val RPC_VERSION = "1"

	/**
	 * @return the connection binder, or null if the Discord app did not open one.
	 * The Discord app then answers through [callback] with a READY or ERROR event.
	 */
	@Throws(RemoteException::class)
	fun openConnection(service: IBinder, applicationId: Long, callback: Callback): IBinder? = call(
		target = service,
		descriptor = SERVICE_DESCRIPTOR,
		code = SERVICE_OPEN_CONNECTION,
		write = {
			writeLong(applicationId)
			writeString(RPC_VERSION)
			writeStrongBinder(callback)
		},
		read = { readStrongBinder() },
	)

	@Throws(RemoteException::class)
	fun send(connection: IBinder, frame: String) = call(
		target = connection,
		descriptor = CONNECTION_DESCRIPTOR,
		code = CONNECTION_SEND,
		write = { writeString(frame) },
		read = {},
	)

	@Throws(RemoteException::class)
	fun close(connection: IBinder) = call(
		target = connection,
		descriptor = CONNECTION_DESCRIPTOR,
		code = CONNECTION_CLOSE,
		write = {},
		read = {},
	)

	private inline fun <T> call(
		target: IBinder,
		descriptor: String,
		code: Int,
		write: Parcel.() -> Unit,
		read: Parcel.() -> T,
	): T {
		val data = Parcel.obtain()
		val reply = Parcel.obtain()
		try {
			data.writeInterfaceToken(descriptor)
			data.write()
			if (!target.transact(code, data, reply, 0)) {
				throw RemoteException("Unknown Discord RPC call $descriptor#$code")
			}
			reply.readException()
			return reply.read()
		} finally {
			reply.recycle()
			data.recycle()
		}
	}

	/**
	 * Receives the frames of the Discord app, on a Binder thread.
	 *
	 * @param discordUid uid of the Discord app, the only caller that is accepted
	 */
	abstract class Callback(private val discordUid: Int) : Binder() {

		abstract fun onMessage(frame: String?)

		abstract fun onClosed(code: Int, reason: String?)

		override fun getInterfaceDescriptor(): String = CALLBACK_DESCRIPTOR

		override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
			if (code != CALLBACK_MESSAGE && code != CALLBACK_CLOSED) {
				// includes INTERFACE_TRANSACTION
				return super.onTransact(code, data, reply, flags)
			}
			val callingUid = Binder.getCallingUid()
			if (callingUid != discordUid) {
				throw SecurityException("Discord RPC callback from unexpected uid $callingUid")
			}
			data.enforceInterface(CALLBACK_DESCRIPTOR)
			if (code == CALLBACK_MESSAGE) {
				onMessage(data.readString())
			} else {
				val closeCode = data.readInt()
				onClosed(closeCode, data.readString())
			}
			reply?.writeNoException()
			return true
		}
	}
}
