package dev.bookah.pdf

import androidx.pdf.view.PdfView
import androidx.pdf.viewer.fragment.PdfViewerFragment

/** Google's PDF viewer with this app's few additions: it tells the activity what happens, and goes back to the last page. */
@OptIn(androidx.pdf.ExperimentalPdfApi::class)
class ReaderFragment : PdfViewerFragment() {
    interface Host {
        fun onImmersive(on: Boolean)
        fun onCannotShow(error: Throwable)
        fun onFirstPage()
        val startPage: Int
    }

    private val host get() = activity as? Host
    private var view: PdfView? = null
    private var placed = false

    /** The page on screen, or null while nothing is shown yet. */
    val page: Int? get() {
        val v = view?.takeIf { placed && it.pdfDocument != null } ?: return null
        // the page in the middle, because scrollToPage puts a page there: with the first visible one every reopening would slip back a page
        return v.viewToPdfPoint(v.width / 2f, v.height / 2f)?.pageNum ?: v.firstVisiblePage
    }

    override fun onPdfViewCreated(pdfView: PdfView) {
        super.onPdfViewCreated(pdfView)
        view = pdfView
        pdfView.addOnFirstContentLoadListener(object : PdfView.OnFirstContentLoadListener {
            override fun onFirstContentLoad() {
                if (!placed) {
                    placed = true
                    val p = host?.startPage ?: 0
                    if (p in 1 until (pdfView.pdfDocument?.pageCount ?: 0)) pdfView.scrollToPage(p)
                }
                host?.onFirstPage()
            }
        })
    }

    override fun onRequestImmersiveMode(enterImmersive: Boolean) { host?.onImmersive(enterImmersive) }
    override fun onLoadDocumentError(error: Throwable) { host?.onCannotShow(error) }
    override fun onDestroyView() { view = null; super.onDestroyView() }
}
