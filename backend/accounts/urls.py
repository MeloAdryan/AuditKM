from django.urls import path
from .views import CurrentUserView, LoginView, LogoutView, RefreshView
from .driver_admin import DriverViewSet

urlpatterns = [
    path("drivers/", DriverViewSet.as_view({"get": "list", "post": "create"}), name="driver-admin-list"),
    path("drivers/<int:pk>/", DriverViewSet.as_view({"get": "retrieve", "patch": "partial_update"}), name="driver-admin-detail"),
    path("login/", LoginView.as_view(), name="login"),
    path("refresh/", RefreshView.as_view(), name="refresh"),
    path("logout/", LogoutView.as_view(), name="logout"),
    path("me/", CurrentUserView.as_view(), name="me"),
]
