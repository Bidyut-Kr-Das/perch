package api

import (
	"io"
	"net/http"
	"strconv"

	"perch/backend/internal/identify"
	"perch/backend/internal/store"
)

func (d Deps) identify(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Barcode string
		Blocks  []identify.Block
	}
	if !readJSON(w, r, &in) {
		return
	}
	res, err := d.Identify.Identify(r.Context(), in.Barcode, in.Blocks)
	if err != nil {
		fail(w, r, err)
		return
	}
	writeJSON(w, http.StatusOK, res)
}

// covers lists the pictures the reader can choose from.
func (d Deps) covers(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	b, err := store.Book(r.Context(), d.DB, id)
	if !failed(w, r, err) {
		writeJSON(w, http.StatusOK, d.Identify.OtherCovers(r.Context(), b))
	}
}

// amazon is for books that came without a link. The address is empty when no edition is known to be sold.
func (d Deps) amazon(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	b, err := store.Book(r.Context(), d.DB, id)
	if !failed(w, r, err) {
		writeJSON(w, http.StatusOK, map[string]string{"url": d.Identify.Amazon.Link(r.Context(), "", b.ISBNs)})
	}
}

// identifyPhoto takes the JPEG itself as the body. The photo is not kept.
func (d Deps) identifyPhoto(w http.ResponseWriter, r *http.Request) {
	jpeg, err := io.ReadAll(http.MaxBytesReader(w, r.Body, 2<<20))
	if err != nil {
		writeErr(w, http.StatusRequestEntityTooLarge, "request too large")
		return
	}
	if http.DetectContentType(jpeg) != "image/jpeg" {
		writeErr(w, http.StatusBadRequest, "not a JPEG")
		return
	}
	res, err := d.Identify.IdentifyPhoto(r.Context(), jpeg)
	if err != nil {
		fail(w, r, err)
		return
	}
	writeJSON(w, http.StatusOK, res)
}
