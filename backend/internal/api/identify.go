package api

import (
	"io"
	"net/http"

	"perch/backend/internal/identify"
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
