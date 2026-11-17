from django.contrib import admin

from .models import Place


@admin.register(Place)
class PlaceAdmin(admin.ModelAdmin):
    list_display = [
        "name",
        "latitude",
        "longitude",
        "radius_m",
        "is_active",
    ]

    list_filter = [
        "is_active",
    ]

    search_fields = [
        "name",
        "address",
    ]

    readonly_fields = [
        "created_at",
        "updated_at",
    ]

    fields = [
        "name",
        "address",
        "latitude",
        "longitude",
        "radius_m",
        "is_active",
        "created_at",
        "updated_at",
    ]

    def has_delete_permission(self, request, obj=None):
        return False