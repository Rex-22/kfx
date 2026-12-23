import dev.ruben.kfx.WindowHandle
import kotlinx.cinterop.*
import platform.windows.*

/** A plain window. kfx doesn't make windows itself. */
class Window(title: String, width: Int, height: Int) : AutoCloseable {
    private val memory = Arena()
    private val message = memory.alloc<MSG>()
    private val hwnd: HWND
    val handle: WindowHandle

    init {
        val instance = GetModuleHandleW(null)!!
        val type = memory.alloc<WNDCLASSW> {
            lpfnWndProc = staticCFunction { hwnd, message, wParam, lParam ->
                if (message == WM_DESTROY.toUInt()) PostQuitMessage(0)
                DefWindowProcW(hwnd, message, wParam, lParam)
            }
            hInstance = instance
            hCursor = LoadCursorW(null, IDC_ARROW)
            lpszClassName = "kfx".wcstr.getPointer(memory)
        }
        RegisterClassW(type.ptr)
        hwnd = CreateWindowExW(
            0u, "kfx", title, (WS_OVERLAPPEDWINDOW or WS_VISIBLE).toUInt(), CW_USEDEFAULT, CW_USEDEFAULT, width, height,
            null, null, instance, null,
        ) ?: error("The window can't be created: error ${GetLastError()}")
        handle = WindowHandle.Win32(hwnd.toLong(), instance.toLong())
    }

    /** Handles what happened since the last call. Returns `false` once the window was closed. */
    fun poll(): Boolean {
        while (PeekMessageW(message.ptr, null, 0u, 0u, PM_REMOVE.toUInt()) != 0) {
            if (message.message == WM_QUIT.toUInt()) return false
            TranslateMessage(message.ptr)
            DispatchMessageW(message.ptr)
        }
        return true
    }

    override fun close() {
        DestroyWindow(hwnd)
        memory.clear()
    }
}
