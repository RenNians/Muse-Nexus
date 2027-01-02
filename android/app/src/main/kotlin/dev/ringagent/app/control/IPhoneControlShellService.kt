// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import android.os.Binder
import android.os.IBinder
import android.os.IInterface
import android.os.Parcel

/**
 * Shizuku 免 Root ADB 引擎受控白名单 Binder IPC 契约。
 *
 * 采用标准 Android [Binder]/[IInterface] 显式协议实现（等价于 AIDL 生成代码）：
 * - 彻底绕开 Windows 非 ASCII 仓库路径下 `aidl.exe` `.d` 文件 GBK/UTF-8 编码冲突；
 * - 保留 Shizuku 标准销毁事务号 `TRANSACTION_destroy = 16777114`；
 * - 严禁暴露任意 shell 字符串执行接口，仅允许固定白名单的 UI 采集与原子手势动作。
 */
interface IPhoneControlShellService : IInterface {

    fun destroy()
    fun getUid(): Int
    fun readForegroundComponent(): String
    fun isForegroundWindowSecure(): Boolean
    fun dumpUiHierarchyXml(): String
    fun tap(x: Int, y: Int): Boolean
    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean
    fun keyEvent(keyCode: Int): Boolean
    fun clearFocusedText(): Boolean
    fun captureScreenPng(): ByteArray

    abstract class Stub : Binder(), IPhoneControlShellService {

        init {
            attachInterface(this, DESCRIPTOR)
        }

        override fun asBinder(): IBinder = this

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            when (code) {
                INTERFACE_TRANSACTION -> {
                    reply?.writeString(DESCRIPTOR)
                    return true
                }
                TRANSACTION_destroy -> {
                    data.enforceInterface(DESCRIPTOR)
                    destroy()
                    reply?.writeNoException()
                    return true
                }
                TRANSACTION_getUid -> {
                    data.enforceInterface(DESCRIPTOR)
                    val res = getUid()
                    reply?.writeNoException()
                    reply?.writeInt(res)
                    return true
                }
                TRANSACTION_readForegroundComponent -> {
                    data.enforceInterface(DESCRIPTOR)
                    val res = readForegroundComponent()
                    reply?.writeNoException()
                    reply?.writeString(res)
                    return true
                }
                TRANSACTION_isForegroundWindowSecure -> {
                    data.enforceInterface(DESCRIPTOR)
                    val res = isForegroundWindowSecure()
                    reply?.writeNoException()
                    reply?.writeInt(if (res) 1 else 0)
                    return true
                }
                TRANSACTION_dumpUiHierarchyXml -> {
                    data.enforceInterface(DESCRIPTOR)
                    val res = dumpUiHierarchyXml()
                    reply?.writeNoException()
                    reply?.writeString(res)
                    return true
                }
                TRANSACTION_tap -> {
                    data.enforceInterface(DESCRIPTOR)
                    val x = data.readInt()
                    val y = data.readInt()
                    val res = tap(x, y)
                    reply?.writeNoException()
                    reply?.writeInt(if (res) 1 else 0)
                    return true
                }
                TRANSACTION_swipe -> {
                    data.enforceInterface(DESCRIPTOR)
                    val x1 = data.readInt()
                    val y1 = data.readInt()
                    val x2 = data.readInt()
                    val y2 = data.readInt()
                    val dur = data.readInt()
                    val res = swipe(x1, y1, x2, y2, dur)
                    reply?.writeNoException()
                    reply?.writeInt(if (res) 1 else 0)
                    return true
                }
                TRANSACTION_keyEvent -> {
                    data.enforceInterface(DESCRIPTOR)
                    val keyCode = data.readInt()
                    val res = keyEvent(keyCode)
                    reply?.writeNoException()
                    reply?.writeInt(if (res) 1 else 0)
                    return true
                }
                TRANSACTION_clearFocusedText -> {
                    data.enforceInterface(DESCRIPTOR)
                    val res = clearFocusedText()
                    reply?.writeNoException()
                    reply?.writeInt(if (res) 1 else 0)
                    return true
                }
                TRANSACTION_captureScreenPng -> {
                    data.enforceInterface(DESCRIPTOR)
                    val res = captureScreenPng()
                    reply?.writeNoException()
                    reply?.writeByteArray(res)
                    return true
                }
                else -> return super.onTransact(code, data, reply, flags)
            }
        }

        private class Proxy(private val remote: IBinder) : IPhoneControlShellService {
            override fun asBinder(): IBinder = remote

            override fun destroy() {
                transactUnit(TRANSACTION_destroy)
            }

            override fun getUid(): Int = transact(TRANSACTION_getUid) { reply -> reply.readInt() }

            override fun readForegroundComponent(): String =
                transact(TRANSACTION_readForegroundComponent) { reply -> reply.readString().orEmpty() }

            override fun isForegroundWindowSecure(): Boolean =
                transact(TRANSACTION_isForegroundWindowSecure) { reply -> reply.readInt() != 0 }

            override fun dumpUiHierarchyXml(): String =
                transact(TRANSACTION_dumpUiHierarchyXml) { reply -> reply.readString().orEmpty() }

            override fun tap(x: Int, y: Int): Boolean =
                transact(
                    code = TRANSACTION_tap,
                    writeArgs = { data ->
                        data.writeInt(x)
                        data.writeInt(y)
                    },
                ) { reply -> reply.readInt() != 0 }

            override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean =
                transact(
                    code = TRANSACTION_swipe,
                    writeArgs = { data ->
                        data.writeInt(x1)
                        data.writeInt(y1)
                        data.writeInt(x2)
                        data.writeInt(y2)
                        data.writeInt(durationMs)
                    },
                ) { reply -> reply.readInt() != 0 }

            override fun keyEvent(keyCode: Int): Boolean =
                transact(
                    code = TRANSACTION_keyEvent,
                    writeArgs = { data -> data.writeInt(keyCode) },
                ) { reply -> reply.readInt() != 0 }

            override fun clearFocusedText(): Boolean =
                transact(TRANSACTION_clearFocusedText) { reply -> reply.readInt() != 0 }

            override fun captureScreenPng(): ByteArray =
                transact(TRANSACTION_captureScreenPng) { reply -> reply.createByteArray() ?: ByteArray(0) }

            private fun transactUnit(code: Int) {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    data.writeInterfaceToken(DESCRIPTOR)
                    remote.transact(code, data, reply, 0)
                    reply.readException()
                } finally {
                    reply.recycle()
                    data.recycle()
                }
            }

            private inline fun <T> transact(
                code: Int,
                writeArgs: (Parcel) -> Unit = {},
                readResult: (Parcel) -> T,
            ): T {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    data.writeInterfaceToken(DESCRIPTOR)
                    writeArgs(data)
                    remote.transact(code, data, reply, 0)
                    reply.readException()
                    return readResult(reply)
                } finally {
                    reply.recycle()
                    data.recycle()
                }
            }
        }

        companion object {
            const val DESCRIPTOR = "dev.ringagent.app.control.IPhoneControlShellService"
            const val TRANSACTION_destroy = 16777114
            const val TRANSACTION_getUid = IBinder.FIRST_CALL_TRANSACTION + 0
            const val TRANSACTION_readForegroundComponent = IBinder.FIRST_CALL_TRANSACTION + 1
            const val TRANSACTION_isForegroundWindowSecure = IBinder.FIRST_CALL_TRANSACTION + 2
            const val TRANSACTION_dumpUiHierarchyXml = IBinder.FIRST_CALL_TRANSACTION + 3
            const val TRANSACTION_tap = IBinder.FIRST_CALL_TRANSACTION + 4
            const val TRANSACTION_swipe = IBinder.FIRST_CALL_TRANSACTION + 5
            const val TRANSACTION_keyEvent = IBinder.FIRST_CALL_TRANSACTION + 6
            const val TRANSACTION_captureScreenPng = IBinder.FIRST_CALL_TRANSACTION + 7
            const val TRANSACTION_clearFocusedText = IBinder.FIRST_CALL_TRANSACTION + 8

            fun asInterface(obj: IBinder?): IPhoneControlShellService? {
                if (obj == null) return null
                val local = obj.queryLocalInterface(DESCRIPTOR)
                if (local is IPhoneControlShellService) return local
                return Proxy(obj)
            }
        }
    }
}
