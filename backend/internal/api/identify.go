package api

import (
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
